package br.ufba.veridt.credits;

import static br.ufba.veridt.shared.tenancy.TenancyTestData.logado;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import br.ufba.veridt.TestcontainersConfiguration;
import br.ufba.veridt.credits.internal.domain.PaymentMethod;
import br.ufba.veridt.credits.internal.gateway.WebhookSignature;
import br.ufba.veridt.credits.internal.service.PaymentReconciliationTask;
import br.ufba.veridt.notification.internal.sender.EmailSender;
import br.ufba.veridt.shared.tenancy.Role;
import br.ufba.veridt.shared.tenancy.TenancyTestData;
import tools.jackson.databind.json.JsonMapper;

/**
 * Mercado Pago de ponta a ponta contra o servidor simulado (CRE-04 a CRE-06): cobrança depois do commit, webhook sem
 * sessão confirmando dentro da organização do pedido, e reconciliação. As organizações são gravadas de verdade, porque
 * a reconciliação passa pelas organizações cadastradas (P16).
 */
@SpringBootTest(properties = { "veridt.payment.provider=mercadopago",
		"veridt.payment.mercadopago.access-token=" + FakeMercadoPago.TOKEN,
		"veridt.payment.mercadopago.webhook-secret=" + FakeMercadoPago.SEGREDO,
		"veridt.payment.mercadopago.notification-url=https://veridt.exemplo/api/payments/webhook/mercadopago",
		"veridt.payment.mercadopago.timeout=2s" })
@AutoConfigureMockMvc
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import({ TestcontainersConfiguration.class, TenancyTestData.TodosAdministradores.class })
class MercadoPagoPaymentTests {

	private static final String COMPRAS = "/api/credits/purchases";

	private static final String WEBHOOK = "/api/payments/webhook/mercadopago";

	private static final FakeMercadoPago MERCADO_PAGO = new FakeMercadoPago();

	@DynamicPropertySource
	static void mercadoPago(DynamicPropertyRegistry registry) {
		registry.add("veridt.payment.mercadopago.base-url", () -> MERCADO_PAGO.url().toString());
	}

	@AfterAll
	static void parar() {
		MERCADO_PAGO.close();
	}

	/** A aprovação pede o e-mail de compra; aqui não há servidor SMTP. */
	@MockitoBean
	private EmailSender emailSender;

	private final MockMvc mvc;
	private final JsonMapper json;
	private final JdbcTemplate dono;
	private final TenancyTestData.OrganizacoesDeTeste organizacoes;
	private final PaymentReconciliationTask reconciliacao;
	private final WebhookSignature assinatura = new WebhookSignature(FakeMercadoPago.SEGREDO,
			java.time.Duration.ofMinutes(5));

	MercadoPagoPaymentTests(MockMvc mvc, JsonMapper json, @Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate dono,
			TenancyTestData.OrganizacoesDeTeste organizacoes, PaymentReconciliationTask reconciliacao) {
		this.mvc = mvc;
		this.json = json;
		this.dono = dono;
		this.organizacoes = organizacoes;
		this.reconciliacao = reconciliacao;
	}

	@BeforeEach
	void preparar() {
		MERCADO_PAGO.limpar();
	}

	@Test
	void pixCriaCobrancaDepoisDoCommitEGravaORoteamento() throws Exception {
		UUID ana = membroDeEscritorio();

		String id = idDe(comprar(ana, CreditsTestData.chave(), PaymentMethod.PIX).andExpect(status().isCreated())
			.andExpect(jsonPath("$.pix.copyPaste").value(org.hamcrest.Matchers.startsWith("00020126PIX-SIMULADO-")))
			.andExpect(jsonPath("$.expiresAt").exists()));

		assertThat(dono.queryForObject("SELECT organizacao_id FROM pagamento_roteamento WHERE pedido_id = ?",
				UUID.class, UUID.fromString(id)))
			.isEqualTo(organizacoes.defaultOrganization(ana).orElseThrow().organizationId());
		assertThat(MERCADO_PAGO.requisicoes()).singleElement()
			.satisfies(requisicao -> assertThat(requisicao.chaveIdempotencia()).isEqualTo(id));
	}

	@Test
	void provedorForaDoArDevolve503ERepetirAChaveCobraDepois() throws Exception {
		UUID ana = membroDeEscritorio();
		String chave = CreditsTestData.chave();
		MERCADO_PAGO.foraDoAr(true);

		comprar(ana, chave, PaymentMethod.PIX).andExpect(status().isServiceUnavailable())
			.andExpect(jsonPath("$.code").value("PAGAMENTO_INDISPONIVEL"));
		UUID pedido = dono.queryForObject("SELECT id FROM pedido_credito WHERE chave_idempotencia = ?", UUID.class,
				chave);
		assertThat(dono.queryForMap("SELECT status, pix_copia_cola FROM pedido_credito WHERE id = ?", pedido))
			.containsEntry("status", "PENDENTE")
			.containsEntry("pix_copia_cola", null);

		MERCADO_PAGO.foraDoAr(false);
		comprar(ana, chave, PaymentMethod.PIX).andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(pedido.toString()))
			.andExpect(jsonPath("$.pix.copyPaste").exists());
	}

	@Test
	void webhookSemSessaoAprovaECreditaUmaVezSo() throws Exception {
		UUID ana = membroDeEscritorio();
		UUID organizacao = organizacoes.defaultOrganization(ana).orElseThrow().organizationId();
		UUID pedido = UUID.fromString(idDe(comprar(ana, CreditsTestData.chave(), PaymentMethod.MERCADO_PAGO)));
		String pagamento = MERCADO_PAGO.pagar(pedido, "approved", new BigDecimal("50.00"));

		notificar(pagamento).andExpect(status().isOk());
		notificar(pagamento).andExpect(status().isOk());

		assertThat(dono.queryForMap("SELECT status, pagamento_provedor_id FROM pedido_credito WHERE id = ?", pedido))
			.containsEntry("status", "APROVADO")
			.containsEntry("pagamento_provedor_id", pagamento);
		assertThat(saldo(organizacao)).isEqualTo(10);
		assertThat(dono.queryForObject("SELECT COUNT(*) FROM movimentacao_credito WHERE referencia_id = ?",
				Integer.class, pedido))
			.isOne();
	}

	@Test
	void webhookComAssinaturaInvalidaE401ENaoCredita() throws Exception {
		UUID ana = membroDeEscritorio();
		UUID pedido = UUID.fromString(idDe(comprar(ana, CreditsTestData.chave(), PaymentMethod.PIX)));
		String pagamento = MERCADO_PAGO.pagar(pedido, "approved", new BigDecimal("50.00"));
		String requisicao = UUID.randomUUID().toString();
		int antes = falhasDaNotificacao("ASSINATURA_INVALIDA");

		mvc.perform(post(WEBHOOK).param("type", "payment")
			.param("data.id", pagamento)
			.header("x-signature", new WebhookSignature("outro-segredo", java.time.Duration.ofMinutes(5))
				.header(requisicao, pagamento, Instant.now().getEpochSecond()))
			.header("x-request-id", requisicao)
			.contentType(MediaType.APPLICATION_JSON)
			.content(corpo(pagamento)))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("NOTIFICACAO_INVALIDA"));
		mvc.perform(post(WEBHOOK).param("type", "payment").param("data.id", pagamento))
			.andExpect(status().isUnauthorized());

		assertThat(dono.queryForObject("SELECT status FROM pedido_credito WHERE id = ?", String.class, pedido))
			.isEqualTo("PENDENTE");
		assertThat(falhasDaNotificacao("ASSINATURA_INVALIDA")).isEqualTo(antes + 2);
	}

	@Test
	void valorDivergenteRecusaOPixSemCreditos() throws Exception {
		UUID ana = membroDeEscritorio();
		UUID organizacao = organizacoes.defaultOrganization(ana).orElseThrow().organizationId();
		UUID pedido = UUID.fromString(idDe(comprar(ana, CreditsTestData.chave(), PaymentMethod.PIX)));

		notificar(MERCADO_PAGO.pagar(pedido, "approved", new BigDecimal("0.01"))).andExpect(status().isOk());

		assertThat(dono.queryForObject("SELECT status FROM pedido_credito WHERE id = ?", String.class, pedido))
			.isEqualTo("RECUSADO");
		assertThat(saldo(organizacao)).isZero();
		assertThat(dono.queryForList("SELECT detalhe FROM auditoria WHERE recurso_id = ? AND resultado = 'FALHA'",
				String.class, pedido))
			.contains("VALOR_DIVERGENTE");
	}

	@Test
	void cartaoRecusadoContinuaPendenteParaOutraTentativa() throws Exception {
		UUID ana = membroDeEscritorio();
		UUID pedido = UUID.fromString(idDe(comprar(ana, CreditsTestData.chave(), PaymentMethod.MERCADO_PAGO)));

		notificar(MERCADO_PAGO.pagar(pedido, "rejected", new BigDecimal("50.00"))).andExpect(status().isOk());

		assertThat(dono.queryForObject("SELECT status FROM pedido_credito WHERE id = ?", String.class, pedido))
			.isEqualTo("PENDENTE");
	}

	@Test
	void pagamentoSemPedidoConhecidoEAceitoEAuditado() throws Exception {
		int antes = falhasDaNotificacao("PEDIDO_INEXISTENTE");

		notificar(MERCADO_PAGO.pagar(UUID.randomUUID(), "approved", BigDecimal.TEN)).andExpect(status().isOk());
		notificar("424242").andExpect(status().isOk());

		assertThat(falhasDaNotificacao("PEDIDO_INEXISTENTE")).isEqualTo(antes + 2);
	}

	@Test
	void reconciliacaoConfirmaOPerdidoExpiraOVencidoEMantemOResto() throws Exception {
		UUID ana = membroDeEscritorio();
		UUID organizacao = organizacoes.defaultOrganization(ana).orElseThrow().organizationId();
		UUID pago = UUID.fromString(idDe(comprar(ana, CreditsTestData.chave(), PaymentMethod.PIX)));
		UUID vencido = UUID.fromString(idDe(comprar(ana, CreditsTestData.chave(), PaymentMethod.MERCADO_PAGO)));
		UUID emDia = UUID.fromString(idDe(comprar(ana, CreditsTestData.chave(), PaymentMethod.MERCADO_PAGO)));
		UUID pagoDepoisDeVencer = UUID.fromString(idDe(comprar(ana, CreditsTestData.chave(), PaymentMethod.PIX)));
		MERCADO_PAGO.pagar(pago, "approved", new BigDecimal("50.00"));
		dono.update("UPDATE pedido_credito SET expira_em = now() - interval '1 minute' WHERE id IN (?, ?)", vencido,
				pagoDepoisDeVencer);

		reconciliacao.run();

		assertThat(statusDe(pago)).isEqualTo("APROVADO");
		assertThat(statusDe(vencido)).isEqualTo("EXPIRADO");
		assertThat(statusDe(emDia)).isEqualTo("PENDENTE");
		assertThat(statusDe(pagoDepoisDeVencer)).isEqualTo("EXPIRADO");
		assertThat(saldo(organizacao)).isEqualTo(10);

		// Pix pago no limite: o provedor aprova depois de expirado, e os créditos são concedidos.
		notificar(MERCADO_PAGO.pagar(pagoDepoisDeVencer, "approved", new BigDecimal("50.00")))
			.andExpect(status().isOk());
		assertThat(statusDe(pagoDepoisDeVencer)).isEqualTo("APROVADO");
		assertThat(saldo(organizacao)).isEqualTo(20);
		assertThat(dono.queryForList("SELECT operacao FROM auditoria WHERE recurso_id = ?", String.class,
				pagoDepoisDeVencer))
			.contains("PEDIDO_EXPIRADO", "PAGAMENTO_APOS_EXPIRAR", "CREDITOS_CONCEDIDOS");
	}

	@Test
	void reconciliacaoComProvedorForaDoArNaoExpiraNada() throws Exception {
		UUID ana = membroDeEscritorio();
		UUID vencido = UUID.fromString(idDe(comprar(ana, CreditsTestData.chave(), PaymentMethod.PIX)));
		dono.update("UPDATE pedido_credito SET expira_em = now() - interval '1 minute' WHERE id = ?", vencido);
		MERCADO_PAGO.foraDoAr(true);

		reconciliacao.run();

		assertThat(statusDe(vencido)).isEqualTo("PENDENTE");
	}

	/** Escritório gravado no banco com a Ana como administradora (a verificação da V9 roda no commit). */
	private UUID membroDeEscritorio() {
		UUID organizacao = UUID.randomUUID();
		UUID usuario = UUID.randomUUID();
		TestcontainersConfiguration.transacaoDoDono(dono).executeWithoutResult(status -> {
			dono.update("INSERT INTO usuario (id, nome_completo, email, senha_hash, cpf, tipo, criado_em) "
					+ "VALUES (?, 'Ana Souza', ?, 'hash', ?, 'COMUM', now())", usuario, usuario + "@exemplo.com",
					String.format("%011d", Math.floorMod(usuario.getLeastSignificantBits(), 100_000_000_000L)));
			dono.update("INSERT INTO organizacao (id, tipo, nome, criado_em) VALUES (?, 'ESCRITORIO', 'Pagamentos', now())",
					organizacao);
			dono.update("INSERT INTO membro_organizacao (id, organizacao_id, usuario_id, papel, entrou_em) "
					+ "VALUES (?, ?, ?, 'ADMINISTRADOR', now())", UUID.randomUUID(), organizacao, usuario);
		});
		organizacoes.definir(usuario, organizacao, Role.ADMINISTRADOR);
		return usuario;
	}

	private ResultActions comprar(UUID usuario, String chave, PaymentMethod metodo) throws Exception {
		return mvc.perform(post(COMPRAS).with(logado(usuario))
			.with(CreditsTestData.csrfDaSpa())
			.with(organizacoes.naTela(usuario))
			.header("Idempotency-Key", chave)
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(CreditsTestData.compra("BASICO", metodo))));
	}

	/** Notificação como o Mercado Pago manda: sem sessão, sem CSRF, assinada. */
	private ResultActions notificar(String pagamento) throws Exception {
		String requisicao = UUID.randomUUID().toString();
		return mvc.perform(post(WEBHOOK).param("type", tipo(pagamento))
			.param("data.id", pagamento)
			.header("x-signature", assinatura.header(requisicao, pagamento, Instant.now().getEpochSecond()))
			.header("x-request-id", requisicao)
			.contentType(MediaType.APPLICATION_JSON)
			.content(corpo(pagamento)));
	}

	private String corpo(String pagamento) {
		return json.writeValueAsString(Map.of("action", tipo(pagamento) + ".updated", "type", tipo(pagamento), "data",
				Map.of("id", pagamento)));
	}

	/** O Pix é avisado como order; o cartão, como payment. */
	private static String tipo(String pagamento) {
		return pagamento.startsWith("ORD") ? "order" : "payment";
	}

	private String idDe(ResultActions resultado) throws Exception {
		return json.readTree(resultado.andReturn().getResponse().getContentAsString()).path("id").asString();
	}

	private String statusDe(UUID pedido) {
		return dono.queryForObject("SELECT status FROM pedido_credito WHERE id = ?", String.class, pedido);
	}

	private int saldo(UUID organizacao) {
		return dono.queryForList("SELECT saldo FROM saldo_organizacao WHERE organizacao_id = ?", Integer.class,
				organizacao).stream().findFirst().orElse(0);
	}

	/** Contagem por detalhe, comparada antes e depois: as linhas de outros testes continuam na tabela. */
	private int falhasDaNotificacao(String detalhe) {
		return dono.queryForObject("""
				SELECT COUNT(*) FROM auditoria
				WHERE operacao = 'NOTIFICACAO_PAGAMENTO' AND resultado = 'FALHA' AND organizacao_id IS NULL
				AND detalhe = ?""", Integer.class, detalhe);
	}

}
