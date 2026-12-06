package br.ufba.veridt;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.boot.flyway.autoconfigure.FlywayConnectionDetails;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import br.ufba.veridt.shared.config.TransactionConfig;

/**
 * Postgres dos testes com os dois usuários da produção (ADR-0004, TEN-06): a aplicação conecta como
 * {@value #APP_USER}, sem posse das tabelas e sujeito ao Row-Level Security; o Flyway e o {@code JdbcTemplate}
 * {@value #OWNER} usam o superusuário do container, para preparar dados e conferir resultados sem passar pelo RLS.
 * <p>
 * Desempenho: um único container por JVM, iniciado no primeiro uso e parado ao fim da JVM, e um banco novo por
 * contexto Spring. Subir o container leva mais de um minuto neste Docker; criar um banco e migrar, poucos segundos.
 * Cada contexto continua com o próprio banco, então as classes de teste não veem os dados umas das outras (vale para
 * {@code DELETE FROM usuario} e para o modo dedicado, que grava a {@code instalacao} na primeira subida). Rode todas as
 * classes necessárias numa só chamada do Maven ({@code -Dtest=A,B,C}) para pagar a subida uma vez.
 * <p>
 * Importa o {@link TransactionConfig}, que informa a organização ativa ao banco em cada transação: os testes de módulo
 * não o encontram sozinhos, porque {@code shared} não é módulo, e sem ele o RLS não mostraria nada.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import(TransactionConfig.class)
public class TestcontainersConfiguration {

	public static final String APP_USER = "veridt_app";

	/** Qualificador do {@code JdbcTemplate} do dono, que ignora o Row-Level Security. */
	public static final String OWNER = "dono";

	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
			DockerImageName.parse("postgres:16-alpine"))
		.withInitScript("db/criar-usuario-aplicacao.sql")
		// O Docker desta máquina às vezes leva mais que o padrão de 60 s para subir o Postgres.
		.withStartupTimeout(Duration.ofMinutes(3))
		// Dados em memória e sem fsync: o banco é descartável. Um pool por contexto em cache pede mais conexões.
		.withTmpFs(Map.of("/var/lib/postgresql/data", "rw"))
		.withCommand("postgres", "-c", "fsync=off", "-c", "synchronous_commit=off", "-c", "full_page_writes=off",
				"-c", "max_connections=500");

	private static final AtomicInteger BANCOS = new AtomicInteger();

	/** Banco novo, vazio, no container compartilhado; o Flyway o migra quando o contexto sobe. */
	public record BancoDeTeste(String jdbcUrl, String username, String password) {
	}

	@Bean
	BancoDeTeste bancoDeTeste() {
		PostgreSQLContainer postgres = postgres();
		String nome = "teste_" + BANCOS.incrementAndGet();
		try (Connection conexao = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(),
				postgres.getPassword()); Statement comando = conexao.createStatement()) {
			comando.execute("CREATE DATABASE " + nome);
		}
		catch (SQLException ex) {
			throw new IllegalStateException("Não foi possível criar o banco de teste " + nome, ex);
		}
		String url = "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/" + nome;
		return new BancoDeTeste(url, postgres.getUsername(), postgres.getPassword());
	}

	@Bean
	JdbcConnectionDetails jdbcConnectionDetails(BancoDeTeste banco) {
		return new JdbcConnectionDetails() {

			@Override
			public String getUsername() {
				return APP_USER;
			}

			@Override
			public String getPassword() {
				return APP_USER;
			}

			@Override
			public String getJdbcUrl() {
				return banco.jdbcUrl();
			}

		};
	}

	/**
	 * As migrations concedem as permissões ao usuário que o container cria ({@value #APP_USER}), não ao
	 * {@code APP_DB_USER} do {@code .env}, que o {@code application.properties} importa quando ele existe.
	 */
	@Bean
	FlywayConfigurationCustomizer usuarioDaAplicacaoNasMigrations() {
		return configuration -> {
			Map<String, String> placeholders = new HashMap<>(configuration.getPlaceholders());
			placeholders.put("usuario_aplicacao", APP_USER);
			configuration.placeholders(placeholders);
		};
	}

	@Bean
	FlywayConnectionDetails flywayConnectionDetails(BancoDeTeste banco) {
		return new FlywayConnectionDetails() {

			@Override
			public String getUsername() {
				return banco.username();
			}

			@Override
			public String getPassword() {
				return banco.password();
			}

			@Override
			public String getJdbcUrl() {
				return banco.jdbcUrl();
			}

		};
	}

	/**
	 * O {@code JdbcTemplate} da aplicação (usuário restrito). Declarado aqui porque o do Boot só existe quando não há
	 * outro bean {@code JdbcTemplate}, e o do dono abaixo o desligaria.
	 */
	@Bean
	@Primary
	JdbcTemplate jdbcTemplate(DataSource dataSource) {
		return new JdbcTemplate(dataSource);
	}

	@Bean
	@Qualifier(OWNER)
	JdbcTemplate donoJdbcTemplate(BancoDeTeste banco) {
		DataSource dataSource = new DriverManagerDataSource(banco.jdbcUrl(), banco.username(), banco.password());
		return new JdbcTemplate(dataSource);
	}

	/**
	 * Transação no {@code JdbcTemplate} do dono, para gravar juntas linhas que os triggers só conferem no commit (uma
	 * organização e seus membros) ou desligar um trigger só dentro dela.
	 */
	public static TransactionTemplate transacaoDoDono(JdbcTemplate dono) {
		return new TransactionTemplate(new DataSourceTransactionManager(dono.getDataSource()));
	}

	/** Inicia o container no primeiro uso; o Ryuk fica desligado nesta máquina, então a JVM o para ao sair. */
	private static synchronized PostgreSQLContainer postgres() {
		if (!POSTGRES.isRunning()) {
			POSTGRES.start();
			Runtime.getRuntime().addShutdownHook(new Thread(POSTGRES::stop, "parar-postgres-de-teste"));
		}
		return POSTGRES;
	}

}
