package br.ufba.veridt;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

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
 * Importa o {@link TransactionConfig}, que informa a organização ativa ao banco em cada transação: os testes de módulo
 * não o encontram sozinhos, porque {@code shared} não é módulo, e sem ele o RLS não mostraria nada.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import(TransactionConfig.class)
public class TestcontainersConfiguration {

	public static final String APP_USER = "veridt_app";

	/** Qualificador do {@code JdbcTemplate} do dono, que ignora o Row-Level Security. */
	public static final String OWNER = "dono";

	@Bean
	PostgreSQLContainer postgresContainer() {
		PostgreSQLContainer container = new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"));
		container.withInitScript("db/criar-usuario-aplicacao.sql");
		// O Docker desta máquina às vezes leva mais que o padrão de 60 s para subir o Postgres.
		container.withStartupTimeout(Duration.ofMinutes(3));
		return container;
	}

	@Bean
	JdbcConnectionDetails jdbcConnectionDetails(PostgreSQLContainer postgres) {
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
				return started(postgres).getJdbcUrl();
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
	FlywayConnectionDetails flywayConnectionDetails(PostgreSQLContainer postgres) {
		return new FlywayConnectionDetails() {

			@Override
			public String getUsername() {
				return started(postgres).getUsername();
			}

			@Override
			public String getPassword() {
				return started(postgres).getPassword();
			}

			@Override
			public String getJdbcUrl() {
				return started(postgres).getJdbcUrl();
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
	JdbcTemplate donoJdbcTemplate(PostgreSQLContainer postgres) {
		PostgreSQLContainer started = started(postgres);
		DataSource dataSource = new DriverManagerDataSource(started.getJdbcUrl(), started.getUsername(),
				started.getPassword());
		return new JdbcTemplate(dataSource);
	}

	/**
	 * Transação no {@code JdbcTemplate} do dono, para gravar juntas linhas que os triggers só conferem no commit (uma
	 * organização e seus membros) ou desligar um trigger só dentro dela.
	 */
	public static TransactionTemplate transacaoDoDono(JdbcTemplate dono) {
		return new TransactionTemplate(new DataSourceTransactionManager(dono.getDataSource()));
	}

	private static PostgreSQLContainer started(PostgreSQLContainer postgres) {
		if (!postgres.isRunning()) {
			postgres.start();
		}
		return postgres;
	}

}
