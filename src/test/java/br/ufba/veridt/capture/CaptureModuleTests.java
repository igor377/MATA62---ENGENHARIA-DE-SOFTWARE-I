package br.ufba.veridt.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.modulith.test.ApplicationModuleTest.BootstrapMode;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.event.TransactionalEventListener;

import br.ufba.veridt.TestcontainersConfiguration;
import br.ufba.veridt.anchoring.EvidenceAnchoring;
import br.ufba.veridt.capture.internal.domain.CaptureType;
import br.ufba.veridt.capture.internal.engine.CaptureEngine;
import br.ufba.veridt.capture.internal.engine.FakeCaptureEngine;
import br.ufba.veridt.capture.internal.engine.FakeCaptureEngine.FakeSession;
import br.ufba.veridt.capture.internal.exception.CaptureCapacityException;
import br.ufba.veridt.capture.internal.exception.UrlNotAllowedException;
import br.ufba.veridt.capture.internal.security.UrlGuard;
import br.ufba.veridt.capture.internal.service.CaptureRegistry;
import br.ufba.veridt.capture.internal.service.CaptureService;
import br.ufba.veridt.capture.internal.service.CaptureService.Outcome;
import br.ufba.veridt.capture.internal.service.CaptureSteps;
import br.ufba.veridt.capture.internal.service.CaptureSteps.StartCommand;
import br.ufba.veridt.credits.CreditLedger;
import br.ufba.veridt.credits.CreditOrigin;
import br.ufba.veridt.credits.InsufficientCreditsException;
import br.ufba.veridt.notification.EmailRequested;
import br.ufba.veridt.notification.EmailType;
import br.ufba.veridt.notification.internal.sender.EmailSender;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.shared.audit.AuditRepository;
import br.ufba.veridt.shared.session.ResponsiblePerson;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.OrganizationTasks;
import br.ufba.veridt.shared.tenancy.Role;
import br.ufba.veridt.storage.FileStorage;
import br.ufba.veridt.storage.InMemoryFileStorage;

/**
 * Captura de ponta a ponta com o motor falso (CAP-02 a CAP-05): créditos, registro, storage e auditoria reais; as
 * partes do vídeo fecham quando o teste manda. Blocos de 1 min em partes de 30 s: cada bloco tem 2 partes.
 */
@ApplicationModuleTest(mode = BootstrapMode.DIRECT_DEPENDENCIES)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@TestPropertySource(properties = { "veridt.capture.engine=FAKE", "veridt.capture.block-duration=1m",
		"veridt.capture.part-duration=30s", "veridt.capture.max-concurrent=2" })
@Import({ TestcontainersConfiguration.class, CaptureModuleTests.TestBeans.class, AuditLog.class,
		AuditRepository.class, OrganizationTasks.class })
class CaptureModuleTests {

	private static final Duration ESPERA = Duration.ofSeconds(20);
	private static final String SITE = "https://exemplo.com.br/pagina";
	private static final String CPF = "52998224725";

	@MockitoBean
	EmailSender emailSender;

	/** A ancoragem não é dependência direta da captura; o pedido dela é coberto em RecordsModuleTests. */
	@MockitoBean
	EvidenceAnchoring anchoring;

	private final CaptureService captures;
	private final CaptureSteps steps;
	private final CaptureRegistry registry;
	private final FakeCaptureEngine engine;
	private final CreditLedger ledger;
	private final EmailRecorder emails;
	private final JdbcTemplate jdbc;
	private final List<UUID> iniciadas = new CopyOnWriteArrayList<>();

	private OrganizationContext organizacao;
	private UUID ana;
	private ResponsiblePerson responsavel;

	CaptureModuleTests(CaptureService captures, CaptureSteps steps, CaptureRegistry registry, CaptureEngine engine,
			CreditLedger ledger, EmailRecorder emails, @Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate jdbc) {
		this.captures = captures;
		this.steps = steps;
		this.registry = registry;
		this.engine = (FakeCaptureEngine) engine;
		this.ledger = ledger;
		this.emails = emails;
		this.jdbc = jdbc;
	}

	@BeforeEach
	void preparar() {
		engine.reset();
		emails.clear();
		organizacao = new OrganizationContext(UUID.randomUUID(), Role.ADMINISTRADOR);
		ana = UUID.randomUUID();
		responsavel = new ResponsiblePerson("Ana Souza", CPF, "ana@exemplo.com");
		// Como numa requisição: a captura herda a organização da thread que a iniciou.
		OrganizationContext.set(organizacao);
	}

	/** Nenhuma captura sobra para o teste seguinte: as que ainda gravam caem, e as vagas voltam. */
	@AfterEach
	void encerrar() {
		for (FakeSession sessao : engine.sessions()) {
			if (!sessao.isClosed()) {
				sessao.crash();
			}
		}
		await().atMost(ESPERA).until(() -> iniciadas.stream().allMatch(id -> registry.find(id).isEmpty()));
		OrganizationContext.clear();
	}

	// CAP-03: tela

	@Test
	void telaDebitaUmCreditoGravaAImagemEConclui() {
		creditar(5);

		Outcome resultado = iniciar(CaptureType.TELA, "chave-tela");
		esperarEstado(resultado, "CONCLUIDA");

		assertThat(resultado.created()).isTrue();
		assertThat(saldo()).isEqualTo(4);
		UUID registro = resultado.session().getRecordId();
		Map<String, Object> linha = jdbc.queryForMap(
				"SELECT status, titulo, url, responsavel_nome, responsavel_cpf FROM registro WHERE id = ?", registro);
		assertThat(linha).containsEntry("status", "CONCLUIDO")
			.containsEntry("url", SITE)
			.containsEntry("responsavel_nome", "Ana Souza")
			.containsEntry("responsavel_cpf", CPF);
		assertThat(jdbc.queryForList("SELECT nome FROM arquivo_registro WHERE registro_id = ? ORDER BY ordem",
				String.class, registro))
			.containsExactly("imagem-0001.png");
		await().atMost(ESPERA).until(() -> emails.received().size() == 1);
		EmailRequested email = emails.received().getFirst();
		assertThat(email.recipient()).isEqualTo("ana@exemplo.com");
		assertThat(email.type()).isEqualTo(EmailType.CAPTURA_CONCLUIDA);
		assertThat(email.parameters()).containsEntry("registroId", registro.toString());
		assertThat(auditoria(resultado)).containsExactly("CAPTURA_INICIADA:SUCESSO", "CAPTURA_CONCLUIDA:SUCESSO");
	}

	@Test
	void semSaldoNadaECriado() {
		assertThatThrownBy(() -> iniciar(CaptureType.TELA, "sem-saldo"))
			.isInstanceOf(InsufficientCreditsException.class);

		assertThat(jdbc.queryForObject("SELECT count(*) FROM sessao_captura WHERE organizacao_id = ?", Integer.class,
				organizacao.organizationId()))
			.isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM registro WHERE organizacao_id = ?", Integer.class,
				organizacao.organizationId()))
			.isZero();
		// A vaga reservada voltou.
		creditar(2);
		iniciar(CaptureType.TELA, "depois-do-credito");
		iniciar(CaptureType.TELA, "outra");
	}

	@Test
	void enderecoInternoERecusadoSemCobrar() {
		creditar(5);

		assertThatThrownBy(() -> captures.start(organizacao, ana, responsavel, CaptureType.TELA, "Interno",
				"http://169.254.169.254/latest/meta-data/", "interno"))
			.isInstanceOf(UrlNotAllowedException.class);

		assertThat(saldo()).isEqualTo(5);
	}

	@Test
	void mesmaChaveDevolveAMesmaCapturaSemNovaCobranca() {
		creditar(5);

		Outcome primeira = iniciar(CaptureType.TELA, "repetida");
		Outcome segunda = iniciar(CaptureType.TELA, "repetida");

		assertThat(segunda.created()).isFalse();
		assertThat(segunda.session().getId()).isEqualTo(primeira.session().getId());
		esperarEstado(primeira, "CONCLUIDA");
		assertThat(saldo()).isEqualTo(4);
	}

	@Test
	void paginaQueNaoAbreFalhaEEstornaOCredito() {
		creditar(5);
		engine.failOnOpen(true);

		Outcome resultado = iniciar(CaptureType.TELA, "nao-abre");
		esperarEstado(resultado, "FALHOU");

		assertThat(saldo()).isEqualTo(5);
		assertThat(sessao(resultado)).containsEntry("motivo", "PAGINA_NAO_ABRIU")
			.containsEntry("creditos_estornados", 1);
		assertThat(statusDoRegistro(resultado)).isEqualTo("INTERROMPIDO");
		assertThat(auditoria(resultado)).containsExactly("CAPTURA_INICIADA:SUCESSO", "CAPTURA_INTERROMPIDA:FALHA",
				"CREDITO_ESTORNADO:SUCESSO");
		assertThat(emails.received()).isEmpty();
	}

	// CAP-04: vídeo

	@Test
	void videoCobraCadaBlocoEConcluiQuandoOSaldoAcaba() {
		creditar(4);

		Outcome resultado = iniciar(CaptureType.VIDEO, "video-saldo");
		FakeSession sessao = gravando();
		sessao.closePart(); // parte 1; a 2 é do mesmo bloco
		sessao.closePart(); // parte 2; a 3 abre o bloco 2 (débito)
		sessao.closePart(); // parte 3
		sessao.closePart(); // parte 4; a 5 abriria o bloco 3, sem saldo
		esperarEstado(resultado, "CONCLUIDA");

		assertThat(saldo()).isZero();
		assertThat(sessao(resultado)).containsEntry("motivo", "SALDO_ESGOTADO")
			.containsEntry("partes", 4)
			.containsEntry("blocos_debitados", 2)
			.containsEntry("creditos_debitados", 4);
		assertThat(arquivos(resultado)).containsExactly("video-0001.ts", "video-0002.ts", "video-0003.ts",
				"video-0004.ts");
		assertThat(statusDoRegistro(resultado)).isEqualTo("CONCLUIDO");
		await().atMost(ESPERA).until(() -> emails.received().size() == 1);
		assertThat(emails.received().getFirst().type()).isEqualTo(EmailType.GRAVACAO_CONCLUIDA);
	}

	@Test
	void pararFechaAParteEmAndamentoEConclui() {
		creditar(10);

		Outcome resultado = iniciar(CaptureType.VIDEO, "video-parar");
		FakeSession sessao = gravando();
		sessao.closePart();
		captures.stop(organizacao, ana, resultado.session().getId());
		esperarEstado(resultado, "CONCLUIDA");

		assertThat(sessao(resultado)).containsEntry("motivo", "PARADA_PELO_USUARIO").containsEntry("partes", 2);
		assertThat(arquivos(resultado)).containsExactly("video-0001.ts", "video-0002.ts");
		assertThat(saldo()).isEqualTo(8);
	}

	@Test
	void quedaDoNavegadorInterrompeEEstornaSoOBlocoEmAndamento() {
		creditar(10);

		Outcome resultado = iniciar(CaptureType.VIDEO, "video-queda");
		FakeSession sessao = gravando();
		sessao.closePart();
		sessao.closePart(); // a parte 3 abre o bloco 2
		assertThat(saldo()).isEqualTo(6);
		sessao.crash();
		esperarEstado(resultado, "INTERROMPIDA");

		// Só o bloco 2 volta: o bloco 1 foi gravado e está no registro.
		assertThat(saldo()).isEqualTo(8);
		assertThat(sessao(resultado)).containsEntry("motivo", "FALHA_DO_MOTOR")
			.containsEntry("creditos_estornados", 2);
		assertThat(arquivos(resultado)).containsExactly("video-0001.ts", "video-0002.ts");
		assertThat(statusDoRegistro(resultado)).isEqualTo("INTERROMPIDO");
	}

	@Test
	void outroMembroNaoVeACaptura() {
		creditar(10);
		Outcome resultado = iniciar(CaptureType.VIDEO, "video-alheio");
		gravando();

		assertThatThrownBy(() -> captures.get(organizacao, UUID.randomUUID(), resultado.session().getId()))
			.isInstanceOf(br.ufba.veridt.capture.internal.exception.CaptureNotFoundException.class);
		assertThatThrownBy(() -> captures.running(UUID.randomUUID(), ana, resultado.session().getId()))
			.isInstanceOf(br.ufba.veridt.capture.internal.exception.CaptureNotFoundException.class);
	}

	// CAP-06: limite de capturas simultâneas

	@Test
	void semVagaRecusaAntesDeCobrar() {
		creditar(10);
		iniciar(CaptureType.VIDEO, "vaga-1");
		iniciar(CaptureType.VIDEO, "vaga-2");

		assertThatThrownBy(() -> iniciar(CaptureType.VIDEO, "vaga-3")).isInstanceOf(CaptureCapacityException.class);

		assertThat(saldo()).isEqualTo(6);
	}

	// CAP-05: recuperação

	@Test
	void recuperacaoNaSubidaInterrompeAsSessoesAtivasEEstornaOBloco() {
		creditar(5);
		CaptureSteps.Started iniciada = steps.start(new StartCommand(organizacao.organizationId(), ana, "orfa",
				CaptureType.VIDEO, "Órfã", SITE, "Ana Souza", CPF));
		assertThat(saldo()).isEqualTo(3);

		int recuperadas = steps.recoverOrganization(organizacao.organizationId());

		assertThat(recuperadas).isEqualTo(1);
		Map<String, Object> linha = jdbc.queryForMap("SELECT estado, motivo FROM sessao_captura WHERE id = ?",
				iniciada.session().getId());
		assertThat(linha).containsEntry("estado", "INTERROMPIDA").containsEntry("motivo", "REINICIO_DO_SISTEMA");
		assertThat(saldo()).isEqualTo(5);
		assertThat(jdbc.queryForObject("SELECT status FROM registro WHERE id = ?", String.class,
				iniciada.record().id()))
			.isEqualTo("INTERROMPIDO");
		// Repetir não estorna de novo.
		assertThat(steps.recoverOrganization(organizacao.organizationId())).isZero();
		assertThat(saldo()).isEqualTo(5);
	}

	@Test
	void bancoRecusaVoltarDeUmEstadoFinal() {
		creditar(5);
		Outcome resultado = iniciar(CaptureType.TELA, "final");
		esperarEstado(resultado, "CONCLUIDA");

		assertThatThrownBy(() -> jdbc.update("UPDATE sessao_captura SET estado = 'EM_ANDAMENTO' WHERE id = ?",
				resultado.session().getId()))
			.isInstanceOf(org.springframework.dao.DataAccessException.class);
	}

	private Outcome iniciar(CaptureType tipo, String chave) {
		Outcome resultado = captures.start(organizacao, ana, responsavel, tipo, "Página de exemplo", SITE, chave);
		iniciadas.add(resultado.session().getId());
		return resultado;
	}

	/** A sessão do navegador falso já com a primeira parte aberta. */
	private FakeSession gravando() {
		await().atMost(ESPERA)
			.until(() -> engine.lastSession() != null && engine.lastSession().currentPart() == 1);
		return engine.lastSession();
	}

	private void esperarEstado(Outcome resultado, String estado) {
		await().atMost(ESPERA)
			.until(() -> estado.equals(jdbc.queryForObject("SELECT estado FROM sessao_captura WHERE id = ?",
					String.class, resultado.session().getId())));
	}

	private Map<String, Object> sessao(Outcome resultado) {
		return jdbc.queryForMap(
				"SELECT motivo, partes, blocos_debitados, creditos_debitados, creditos_estornados FROM sessao_captura WHERE id = ?",
				resultado.session().getId());
	}

	private String statusDoRegistro(Outcome resultado) {
		return jdbc.queryForObject("SELECT status FROM registro WHERE id = ?", String.class,
				resultado.session().getRecordId());
	}

	private List<String> arquivos(Outcome resultado) {
		return jdbc.queryForList("SELECT nome FROM arquivo_registro WHERE registro_id = ? ORDER BY ordem",
				String.class, resultado.session().getRecordId());
	}

	private List<String> auditoria(Outcome resultado) {
		return jdbc.queryForList(
				"SELECT operacao || ':' || resultado FROM auditoria WHERE recurso_id = ? ORDER BY seq", String.class,
				resultado.session().getId());
	}

	private void creditar(int creditos) {
		ledger.credit(organizacao.organizationId(), ana, creditos, CreditOrigin.COMPRA, null,
				UUID.randomUUID().toString());
	}

	private int saldo() {
		return ledger.balance(organizacao.organizationId());
	}

	static class EmailRecorder {

		private final List<EmailRequested> received = new CopyOnWriteArrayList<>();

		@TransactionalEventListener
		void on(EmailRequested event) {
			received.add(event);
		}

		List<EmailRequested> received() {
			return List.copyOf(received);
		}

		void clear() {
			received.clear();
		}

	}

	@TestConfiguration(proxyBeanMethods = false)
	static class TestBeans {

		/** O storage é outro módulo: aqui entra a implementação em memória. */
		@Bean
		@Primary
		FileStorage memoryFileStorage() {
			return new InMemoryFileStorage();
		}

		/** Sem DNS de verdade: todo nome resolve para um endereço público de documentação. */
		@Bean
		@Primary
		UrlGuard.HostResolver publicHostResolver() {
			return host -> host.matches("[0-9.]+") ? new InetAddress[] { InetAddress.getByName(host) }
					: new InetAddress[] { InetAddress.getByName("93.184.216.34") };
		}

		@Bean
		EmailRecorder emailRecorder() {
			return new EmailRecorder();
		}

	}

}
