package br.ufba.veridt.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import br.ufba.veridt.TestcontainersConfiguration;
import br.ufba.veridt.notification.internal.sender.EmailSender;
import br.ufba.veridt.shared.audit.AuditChainVerifier;
import br.ufba.veridt.shared.audit.AuditChainVerifier.ChainBreak;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.shared.audit.AuditOperation;
import br.ufba.veridt.shared.audit.AuditStream;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Role;
import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Auditoria por organização (AUD-02, P14/P15): um fluxo da instalação e um por organização, cada um com a sua cabeça,
 * gênese ligada ao fluxo da instalação, RLS e as rotas do administrador.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import(TestcontainersConfiguration.class)
class AuditStreamTests {

	private static final String AUDITORIA = "/api/organizations/active/audit";

	enum TestOperation implements AuditOperation {
		TESTE_FLUXO
	}

	@MockitoBean
	private EmailSender emailSender;

	private final MockMvc mvc;
	private final JsonMapper json;
	private final AuditLog auditLog;
	private final AuditChainVerifier verifier;
	/** Usuário da aplicação: RLS vale. */
	private final JdbcTemplate app;
	private final TransactionTemplate transacaoDoApp;
	/** Dono: ignora o RLS e altera a tabela nos testes de adulteração. */
	private final JdbcTemplate dono;
	private final TransactionTemplate transacaoDoDono;
	private final OrganizacaoWebDados dados;

	AuditStreamTests(MockMvc mvc, JsonMapper json, AuditLog auditLog, AuditChainVerifier verifier, JdbcTemplate app,
			PlatformTransactionManager transactionManager,
			@Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate dono) {
		this.mvc = mvc;
		this.json = json;
		this.auditLog = auditLog;
		this.verifier = verifier;
		this.app = app;
		this.transacaoDoApp = new TransactionTemplate(transactionManager);
		this.dono = dono;
		this.transacaoDoDono = TestcontainersConfiguration.transacaoDoDono(dono);
		this.dados = new OrganizacaoWebDados(mvc, json, dono);
	}

	@AfterEach
	void limparContexto() {
		OrganizationContext.clear();
	}

	@Test
	void organizacaoNovaNasceComGeneseLigadaAoFluxoDaInstalacao() throws Exception {
		String admin = dados.cadastrar();
		UUID escritorio = dados.escritorio(Map.of(dados.usuario(admin), "ADMINISTRADOR"));

		Map<String, Object> genese = dono.queryForMap(
				"SELECT operacao, detalhe, hash_anterior, versao_formato FROM auditoria "
						+ "WHERE organizacao_id = ? AND seq = 1", escritorio);
		assertThat(genese).containsEntry("operacao", "GENESE_ORGANIZACAO").containsEntry("versao_formato", 2);
		long seqDaInstalacao = Long.parseLong(((String) genese.get("detalhe")).substring("INSTALACAO:".length()));
		assertThat(dono.queryForObject("SELECT hash FROM auditoria WHERE organizacao_id IS NULL AND seq = ?",
				String.class, seqDaInstalacao))
			.isEqualTo(genese.get("hash_anterior"));
		assertThat(verifier.verify(AuditStream.organization(escritorio))).isEmpty();
		assertThat(verifier.verifyGenesisLink(escritorio)).isEmpty();
	}

	@Test
	void geneseDeOrganizacoesExistentesEIdempotente() {
		UUID semFluxo = UUID.randomUUID();

		assertThat(dono.queryForObject("SELECT criar_genese_organizacao(?)", Boolean.class, semFluxo)).isTrue();
		assertThat(dono.queryForObject("SELECT criar_genese_organizacao(?)", Boolean.class, semFluxo)).isFalse();
		assertThat(dono.queryForObject("SELECT criar_geneses_pendentes()", Integer.class)).isZero();
		assertThat(dono.queryForObject("SELECT COUNT(*) FROM auditoria WHERE organizacao_id = ?", Integer.class,
				semFluxo))
			.isOne();
		assertThat(verifier.verifyGenesisLink(semFluxo)).isEmpty();
	}

	/** Uma transação aberta no fluxo de A trava só a cabeça de A: o fluxo de B segue. */
	@Test
	void fluxosDeOrganizacoesDiferentesNaoSeBloqueiam() throws Exception {
		UUID orgA = UUID.randomUUID();
		UUID orgB = UUID.randomUUID();
		UUID usuario = UUID.randomUUID();
		registrar(orgA, usuario);
		CountDownLatch aTravada = new CountDownLatch(1);
		CountDownLatch liberar = new CountDownLatch(1);

		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			Future<?> transacaoDeA = executor.submit(() -> transacaoDoDono.executeWithoutResult(status -> {
				dono.update("""
						INSERT INTO auditoria (id, ocorrido_em, organizacao_id, usuario_id, operacao, resultado)
						VALUES (?, now(), ?, ?, 'TESTE_FLUXO', 'SUCESSO')
						""", UUID.randomUUID(), orgA, usuario);
				aTravada.countDown();
				aguardar(liberar);
			}));
			assertThat(aTravada.await(10, TimeUnit.SECONDS)).isTrue();
			try {
				Future<?> emB = executor.submit(() -> registrar(orgB, usuario));
				emB.get(10, TimeUnit.SECONDS);
			}
			finally {
				liberar.countDown();
			}
			transacaoDeA.get(10, TimeUnit.SECONDS);
		}

		assertThat(verifier.verify(AuditStream.organization(orgA))).isEmpty();
		assertThat(verifier.verify(AuditStream.organization(orgB))).isEmpty();
	}

	@Test
	void adulterarOFluxoDeAQuebraSoA() {
		UUID orgA = UUID.randomUUID();
		UUID orgB = UUID.randomUUID();
		UUID usuario = UUID.randomUUID();
		registrar(orgA, usuario);
		registrar(orgB, usuario);
		long seq = dono.queryForObject("SELECT seq FROM auditoria WHERE organizacao_id = ? AND usuario_id = ?",
				Long.class, orgA, usuario);

		comTriggerDesligada(() -> dono.update(
				"UPDATE auditoria SET resultado = 'FALHA' WHERE organizacao_id = ? AND seq = ?", orgA, seq));
		try {
			assertThat(verifier.verify(AuditStream.organization(orgA)))
				.contains(new ChainBreak(orgA, seq, ChainBreak.Reason.HASH_DIVERGENTE));
			assertThat(verifier.verify(AuditStream.organization(orgB))).isEmpty();
			assertThat(verifier.verify()).isEmpty();
		}
		finally {
			comTriggerDesligada(() -> dono.update(
					"UPDATE auditoria SET resultado = 'SUCESSO' WHERE organizacao_id = ? AND seq = ?", orgA, seq));
		}
		assertThat(verifier.verify(AuditStream.organization(orgA))).isEmpty();
	}

	/** A versão anterior (rollback, ADR-0006) grava sem organização e com IP: cai no formato 2, sem IP na cadeia. */
	@Test
	void insertDaVersaoAnteriorComIpViraFormato2() {
		UUID usuario = UUID.randomUUID();

		dono.update("""
				INSERT INTO auditoria (id, ocorrido_em, usuario_id, operacao, resultado, ip_origem, agente_usuario)
				VALUES (?, now(), ?, 'TESTE_FLUXO', 'SUCESSO', '192.0.2.10', 'Antigo/1.0')
				""", UUID.randomUUID(), usuario);

		Map<String, Object> linha = dono.queryForMap("""
				SELECT a.organizacao_id, a.versao_formato, a.ip_origem, a.agente_usuario, a.origem_compromisso,
					host(o.ip_origem) AS ip, o.agente_usuario AS agente
				FROM auditoria a JOIN auditoria_origem o ON o.auditoria_id = a.id WHERE a.usuario_id = ?
				""", usuario);
		assertThat(linha.get("organizacao_id")).isNull();
		assertThat(linha).containsEntry("versao_formato", 2)
			.containsEntry("ip_origem", null)
			.containsEntry("agente_usuario", null)
			.containsEntry("ip", "192.0.2.10")
			.containsEntry("agente", "Antigo/1.0");
		assertThat((String) linha.get("origem_compromisso")).hasSize(64);
		assertThat(verifier.verify()).isEmpty();
	}

	@Test
	void rlsMostraSoOFluxoDaOrganizacaoDaTransacao() {
		UUID orgA = UUID.randomUUID();
		UUID orgB = UUID.randomUUID();
		UUID usuario = UUID.randomUUID();
		registrar(orgA, usuario);
		registrar(orgB, usuario);

		List<UUID> vistasEmA = naOrganizacao(orgA, () -> app.queryForList(
				"SELECT DISTINCT organizacao_id FROM auditoria WHERE organizacao_id IS NOT NULL", UUID.class));
		Integer instalacaoVistaEmA = naOrganizacao(orgA,
				() -> app.queryForObject("SELECT COUNT(*) FROM auditoria WHERE organizacao_id IS NULL", Integer.class));
		Integer organizacoesSemContexto = transacaoDoApp.execute(status -> app.queryForObject(
				"SELECT COUNT(*) FROM auditoria WHERE organizacao_id IS NOT NULL", Integer.class));

		assertThat(vistasEmA).containsExactly(orgA);
		assertThat(instalacaoVistaEmA).isZero();
		assertThat(organizacoesSemContexto).isZero();
		assertThatThrownBy(() -> naOrganizacao(orgA, () -> app.update("""
				INSERT INTO auditoria (id, ocorrido_em, organizacao_id, operacao, resultado)
				VALUES (?, now(), ?, 'TESTE_FLUXO', 'SUCESSO')
				""", UUID.randomUUID(), orgB)))
			.hasStackTraceContaining("row-level security");
	}

	@Test
	void administradorVerificaEExportaSoOFluxoDaOrganizacao() throws Exception {
		String admin = dados.cadastrar();
		String registrador = dados.cadastrar();
		UUID escritorio = dados.escritorio(
				Map.of(dados.usuario(admin), "ADMINISTRADOR", dados.usuario(registrador), "REGISTRADOR"));
		registrar(UUID.randomUUID(), dados.usuario(admin));
		Cookie sessao = dados.loginNa(admin, escritorio);

		mvc.perform(get(AUDITORIA + "/verification").cookie(sessao))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.valid").value(true));

		String ndjson = mvc.perform(get(AUDITORIA + "/export").cookie(sessao))
			.andExpect(status().isOk())
			.andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("attachment")))
			.andReturn()
			.getResponse()
			.getContentAsString();
		List<JsonNode> linhas = ndjson.lines().map(json::readTree).toList();
		assertThat(linhas).isNotEmpty()
			.allSatisfy(linha -> assertThat(linha.path("organizacaoId").asString()).isEqualTo(escritorio.toString()));
		assertThat(linhas.getFirst().path("operacao").asString()).isEqualTo("GENESE_ORGANIZACAO");
		assertThat(linhas).extracting(linha -> linha.path("operacao").asString())
			.contains("TROCA_ORGANIZACAO_ATIVA", "VERIFICACAO_AUDITORIA");
		assertThat(ndjson).doesNotContain("\"ip", "agente", "127.0.0.1");

		Cookie doRegistrador = dados.loginNa(registrador, escritorio);
		mvc.perform(get(AUDITORIA + "/verification").cookie(doRegistrador)).andExpect(status().isForbidden());
		mvc.perform(get(AUDITORIA + "/export").cookie(doRegistrador)).andExpect(status().isForbidden());

		Map<String, Object> verificacao = dono.queryForMap("""
				SELECT papel, usuario_id FROM auditoria
				WHERE organizacao_id = ? AND operacao = 'VERIFICACAO_AUDITORIA' AND ocorrido_em >= ?
				""", escritorio, OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(5));
		assertThat(verificacao).containsEntry("papel", "ADMINISTRADOR")
			.containsEntry("usuario_id", dados.usuario(admin));
	}

	/** Grava um sucesso no fluxo da organização, com ela no contexto (papel ADMINISTRADOR). */
	private void registrar(UUID organizacao, UUID usuario) {
		OrganizationContext.runAs(new OrganizationContext(organizacao, Role.ADMINISTRADOR),
				() -> auditLog.recordSuccess(TestOperation.TESTE_FLUXO, usuario));
	}

	private <T> T naOrganizacao(UUID organizacao, java.util.function.Supplier<T> tarefa) {
		return OrganizationContext.callAs(new OrganizationContext(organizacao, Role.ADMINISTRADOR),
				() -> transacaoDoApp.execute(status -> tarefa.get()));
	}

	/** Desliga a trigger de imutabilidade só dentro da transação: nenhuma outra sessão a vê desligada. */
	private void comTriggerDesligada(Runnable alteracao) {
		transacaoDoDono.executeWithoutResult(status -> {
			dono.execute("ALTER TABLE auditoria DISABLE TRIGGER auditoria_somente_insercao_trg");
			alteracao.run();
			dono.execute("ALTER TABLE auditoria ENABLE TRIGGER auditoria_somente_insercao_trg");
		});
	}

	private static void aguardar(CountDownLatch latch) {
		try {
			if (!latch.await(30, TimeUnit.SECONDS)) {
				throw new IllegalStateException("Tempo esgotado esperando a outra transação");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

}
