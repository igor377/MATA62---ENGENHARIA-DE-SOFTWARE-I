package br.ufba.veridt.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import br.ufba.veridt.TestcontainersConfiguration;
import br.ufba.veridt.notification.internal.sender.EmailSender;
import br.ufba.veridt.records.NewRecord;
import br.ufba.veridt.records.RecordWriter;
import br.ufba.veridt.shared.audit.AuditChainVerifier;
import br.ufba.veridt.shared.audit.AuditStream;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Role;
import jakarta.servlet.http.Cookie;
import tools.jackson.databind.json.JsonMapper;

/**
 * TEN-11: os scripts SQL de {@code deploy/migrar-organizacao} levam um escritório de um banco para outro, recém-migrado,
 * sem levar o que é de outras organizações e sem quebrar a cadeia da auditoria.
 */
@SpringBootTest(properties = "veridt.payment.simulation-enabled=true")
@AutoConfigureMockMvc
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import(TestcontainersConfiguration.class)
class OrganizationMigrationTests {

	@MockitoBean
	private EmailSender emailSender;

	private final MockMvc mvc;
	private final JsonMapper json;
	private final JdbcTemplate origem;
	private final RecordWriter records;
	private final TransactionTemplate transaction;
	private final OrganizacaoWebDados dados;

	OrganizationMigrationTests(MockMvc mvc, JsonMapper json,
			@Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate origem, RecordWriter records,
			TransactionTemplate transaction) {
		this.mvc = mvc;
		this.json = json;
		this.origem = origem;
		this.records = records;
		this.transaction = transaction;
		this.dados = new OrganizacaoWebDados(mvc, json, origem);
	}

	@Test
	void escritorioVaiParaOutroBancoComAAuditoriaIntegraEDeixaDeAparecerNaOrigem() throws Exception {
		String admin = dados.cadastrar();
		String registrador = dados.cadastrar();
		String deFora = dados.cadastrar();
		UUID escritorio = dados.escritorio(Map.of(dados.usuario(admin), "ADMINISTRADOR", dados.usuario(registrador),
				"REGISTRADOR"));
		Cookie sessao = dados.loginNa(admin, escritorio);
		comprarEAprovar(sessao, escritorio);
		OrganizationContext.runAs(new OrganizationContext(escritorio, Role.ADMINISTRADOR),
				() -> transaction.executeWithoutResult(status -> records.start(escritorio, dados.usuario(admin),
						new NewRecord("Página", "https://exemplo.com/", "Ana Souza"))));

		PostgreSQLContainer postgres = TestcontainersConfiguration.postgres();
		String bancoOrigem = origem.queryForObject("SELECT current_database()", String.class);
		String bancoDestino = "destino_" + UUID.randomUUID().toString().replace("-", "");
		origem.execute("CREATE DATABASE " + bancoDestino);
		DataSource destinoDataSource = new DriverManagerDataSource(
				"jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/" + bancoDestino,
				postgres.getUsername(), postgres.getPassword());
		Flyway.configure()
			.dataSource(destinoDataSource)
			.placeholders(Map.of("usuario_aplicacao", TestcontainersConfiguration.APP_USER))
			.load()
			.migrate();
		for (String script : new String[] { "exportar.sql", "importar.sql", "desativar.sql" }) {
			postgres.copyFileToContainer(
					MountableFile.forHostPath(Path.of("deploy", "migrar-organizacao", script)), "/tmp/ten11/" + script);
		}
		postgres.execInContainer("sh", "-c", "rm -rf /tmp/ten11/dados && mkdir -p /tmp/ten11/dados");

		psql(bancoOrigem, "exportar.sql", "org=" + escritorio, "dir=/tmp/ten11/dados");
		psql(bancoDestino, "importar.sql", "dir=/tmp/ten11/dados");

		JdbcTemplate destino = new JdbcTemplate(destinoDataSource);
		assertThat(destino.queryForList("SELECT id FROM organizacao", UUID.class)).containsExactly(escritorio);
		assertThat(destino.queryForList("SELECT email FROM usuario", String.class))
			.containsExactlyInAnyOrder(admin, registrador)
			.doesNotContain(deFora);
		assertThat(destino.queryForObject("SELECT saldo FROM saldo_organizacao", Integer.class)).isEqualTo(10);
		assertThat(destino.queryForObject("SELECT count(*) FROM pedido_credito p JOIN pacote_credito c "
				+ "ON c.id = p.pacote_id AND c.codigo = p.pacote_codigo", Integer.class)).isEqualTo(1);
		assertThat(destino.queryForObject("SELECT count(*) FROM registro", Integer.class)).isEqualTo(1);
		AuditChainVerifier verificador = new AuditChainVerifier(destino,
				new DataSourceTransactionManager(destinoDataSource));
		assertThat(verificador.verify()).isEmpty();
		assertThat(verificador.verify(AuditStream.organization(escritorio))).isEmpty();
		assertThat(verificador.verifyGenesisLink(escritorio)).isEmpty();
		// Num banco que já tem dados a importação é recusada.
		assertThat(executar(bancoDestino, "importar.sql", "dir=/tmp/ten11/dados").getStderr()).contains("banco vazio");

		psql(bancoOrigem, "desativar.sql", "org=" + escritorio);

		Cookie depois = dados.login(admin);
		mvc.perform(get("/api/organizations").cookie(depois))
			.andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].id").value(dados.pessoal(admin).toString()));
		mvc.perform(put("/api/organizations/active").cookie(depois)
			.with(OrganizacaoWebDados.csrfDaSpa())
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(Map.of("organizationId", escritorio.toString()))))
			.andExpect(status().isNotFound());
	}

	private void comprarEAprovar(Cookie sessao, UUID escritorio) throws Exception {
		Map<String, String> faturamento = Map.of("fullName", "Ana Souza", "email", "ana@exemplo.com", "phone",
				"71999998888", "cpf", "52998224725", "cep", "40170110", "street", "Rua", "number", "1",
				"neighborhood", "Ondina", "city", "Salvador", "state", "BA");
		String resposta = mvc
			.perform(dados.escrita(post("/api/credits/purchases").header("Idempotency-Key", UUID.randomUUID()), sessao,
					escritorio, Map.of("packageId", "BASICO", "method", "PIX", "billing", faturamento)))
			.andExpect(status().isCreated())
			.andReturn()
			.getResponse()
			.getContentAsString();
		String pedido = json.readTree(resposta).path("id").asString();
		mvc.perform(dados.escrita(post("/api/credits/payments/" + pedido + "/simulation"), sessao, escritorio,
				Map.of("approved", true)))
			.andExpect(status().isOk());
	}

	private void psql(String banco, String script, String... variaveis) throws Exception {
		var resultado = executar(banco, script, variaveis);
		assertThat(resultado.getExitCode()).as(script + ": " + resultado.getStderr()).isZero();
	}

	private org.testcontainers.containers.Container.ExecResult executar(String banco, String script,
			String... variaveis) throws Exception {
		PostgreSQLContainer postgres = TestcontainersConfiguration.postgres();
		List<String> comando = new ArrayList<>(
				List.of("psql", "-v", "ON_ERROR_STOP=1", "-U", postgres.getUsername(), "-d", banco));
		for (String variavel : variaveis) {
			comando.add("-v");
			comando.add(variavel);
		}
		comando.add("-f");
		comando.add("/tmp/ten11/" + script);
		return postgres.execInContainer(comando.toArray(String[]::new));
	}

}
