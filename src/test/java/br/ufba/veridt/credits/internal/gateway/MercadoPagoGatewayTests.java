package br.ufba.veridt.credits.internal.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.Period;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import br.ufba.veridt.credits.FakeMercadoPago;
import br.ufba.veridt.credits.internal.config.PaymentProperties;
import br.ufba.veridt.credits.internal.domain.PaymentMethod;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** CRE-04 e CRE-05: cliente do Mercado Pago contra o servidor simulado e assinatura das notificações. Sem Spring. */
class MercadoPagoGatewayTests {

	private static final String WEBHOOK = "https://veridt.exemplo/api/payments/webhook/mercadopago";

	private final FakeMercadoPago mercadoPago = new FakeMercadoPago();

	private final MercadoPagoGateway gateway = new MercadoPagoGateway(propriedades(mercadoPago.url(), FakeMercadoPago.TOKEN),
			JsonMapper.builder().build());

	@AfterEach
	void parar() {
		mercadoPago.close();
	}

	@Test
	void pixLevaReferenciaIdempotenciaPagadorEPrazo() {
		UUID pedido = UUID.randomUUID();
		Instant prazo = Instant.parse("2026-12-07T10:00:00Z");

		PaymentSession sessao = gateway.start(inicio(pedido, PaymentMethod.PIX, prazo));

		assertThat(sessao.pix().copyPaste()).startsWith("00020126PIX-SIMULADO-");
		assertThat(sessao.pix().qrCodeImage()).isEqualTo("data:image/png;base64,iVBORw0KGgo=");
		assertThat(sessao.pix().expiresAt()).isEqualTo(prazo);
		assertThat(sessao.externalId()).matches("ORD[0-9]+");
		FakeMercadoPago.Requisicao requisicao = mercadoPago.requisicoes().getFirst();
		assertThat(requisicao.caminho()).isEqualTo("/v1/orders");
		assertThat(requisicao.autorizacao()).isEqualTo("Bearer " + FakeMercadoPago.TOKEN);
		assertThat(requisicao.chaveIdempotencia()).isEqualTo(pedido.toString());
		JsonNode corpo = requisicao.corpo();
		assertThat(corpo.path("type").asString()).isEqualTo("online");
		assertThat(corpo.path("external_reference").asString()).isEqualTo(pedido.toString());
		assertThat(corpo.path("total_amount").asString()).isEqualTo("150.00");
		JsonNode cobranca = corpo.path("transactions").path("payments").path(0);
		assertThat(cobranca.path("amount").asString()).isEqualTo("150.00");
		assertThat(cobranca.path("payment_method").path("id").asString()).isEqualTo("pix");
		// O prazo vai como duração a partir de agora.
		assertThat(cobranca.path("expiration_time").asString()).startsWith("PT");
		assertThat(corpo.path("payer").path("first_name").asString()).isEqualTo("Ana");
		assertThat(corpo.path("payer").path("last_name").asString()).isEqualTo("Souza");
		assertThat(corpo.path("payer").path("email").asString()).isEqualTo("ana@exemplo.com");
		assertThat(corpo.path("payer").path("identification").path("number").asString()).isEqualTo("52998224725");
	}

	@Test
	void cartaoCriaPreferenciaComRetornoParaOPedido() {
		UUID pedido = UUID.randomUUID();

		PaymentSession sessao = gateway.start(inicio(pedido, PaymentMethod.MERCADO_PAGO, Instant.now()));

		assertThat(sessao.checkoutUrl()).startsWith("https://mercadopago.simulado/checkout/pref-");
		assertThat(sessao.externalId()).startsWith("pref-");
		assertThat(sessao.pix()).isNull();
		JsonNode corpo = mercadoPago.requisicoes().getFirst().corpo();
		assertThat(corpo.path("external_reference").asString()).isEqualTo(pedido.toString());
		assertThat(corpo.path("items").get(0).path("unit_price").decimalValue()).isEqualByComparingTo("150.00");
		assertThat(corpo.path("back_urls").path("success").asString())
			.isEqualTo("http://localhost:3000/creditos/pagamento/" + pedido);
		// Retorno automático só com HTTPS: com localhost o Mercado Pago responde 400.
		assertThat(corpo.has("auto_return")).isFalse();
	}

	@Test
	void consultaPeloIdEPeloPedidoPrefereOAprovado() {
		UUID pedido = UUID.randomUUID();
		String id = mercadoPago.pagar(pedido, "approved", new BigDecimal("150.00"));

		assertThat(gateway.findPayment(id)).hasValueSatisfying(pagamento -> {
			assertThat(pagamento.purchaseId()).isEqualTo(pedido);
			assertThat(pagamento.state()).isEqualTo(ProviderPaymentState.APROVADO);
			assertThat(pagamento.amount()).isEqualByComparingTo("150.00");
		});
		assertThat(gateway.findByPurchase(pedido, PaymentMethod.MERCADO_PAGO, Instant.now())).map(ProviderPayment::id)
			.hasValue(id);
		assertThat(gateway.findByPurchase(UUID.randomUUID(), PaymentMethod.MERCADO_PAGO, Instant.now())).isEmpty();
		assertThat(gateway.findPayment("999")).isEmpty();
		// Só dígitos chegam à URL.
		assertThat(gateway.findPayment("../v1/outro")).isEmpty();
	}

	@Test
	void consultaDaOrderDoPix() {
		UUID pedido = UUID.randomUUID();
		String id = gateway.start(inicio(pedido, PaymentMethod.PIX, Instant.now().plusSeconds(1800))).externalId();
		assertThat(gateway.findPayment(id)).map(ProviderPayment::state).hasValue(ProviderPaymentState.PENDENTE);

		mercadoPago.pagar(pedido, "approved", new BigDecimal("150.00"));

		assertThat(gateway.findByPurchase(pedido, PaymentMethod.PIX, Instant.now())).hasValueSatisfying(pagamento -> {
			assertThat(pagamento.id()).isEqualTo(id);
			assertThat(pagamento.purchaseId()).isEqualTo(pedido);
			assertThat(pagamento.state()).isEqualTo(ProviderPaymentState.APROVADO);
			assertThat(pagamento.amount()).isEqualByComparingTo("150.00");
		});
		assertThat(MercadoPagoGateway.orderState("canceled", "expired")).isEqualTo(ProviderPaymentState.PENDENTE);
		assertThat(MercadoPagoGateway.orderState("failed", "failed")).isEqualTo(ProviderPaymentState.RECUSADO);
		assertThat(MercadoPagoGateway.orderState("processed", "accredited")).isEqualTo(ProviderPaymentState.APROVADO);
	}

	@Test
	void estadosDoMercadoPago() {
		assertThat(MercadoPagoGateway.state("approved")).isEqualTo(ProviderPaymentState.APROVADO);
		assertThat(MercadoPagoGateway.state("rejected")).isEqualTo(ProviderPaymentState.RECUSADO);
		assertThat(MercadoPagoGateway.state("cancelled")).isEqualTo(ProviderPaymentState.RECUSADO);
		assertThat(MercadoPagoGateway.state("in_process")).isEqualTo(ProviderPaymentState.PENDENTE);
		assertThat(MercadoPagoGateway.state("pending")).isEqualTo(ProviderPaymentState.PENDENTE);
	}

	@Test
	void foraDoArOuCredencialRecusadaFicaIndisponivel() {
		mercadoPago.foraDoAr(true);
		assertThatThrownBy(() -> gateway.start(inicio(UUID.randomUUID(), PaymentMethod.PIX, Instant.now())))
			.isInstanceOf(PaymentUnavailableException.class);
		assertThatThrownBy(() -> gateway.findByPurchase(UUID.randomUUID(), PaymentMethod.PIX, Instant.now()))
			.isInstanceOf(PaymentUnavailableException.class);

		mercadoPago.foraDoAr(false);
		MercadoPagoGateway semCredencial = new MercadoPagoGateway(propriedades(mercadoPago.url(), "TEST-errado"),
				JsonMapper.builder().build());
		assertThatThrownBy(() -> semCredencial.start(inicio(UUID.randomUUID(), PaymentMethod.PIX, Instant.now())))
			.isInstanceOf(PaymentUnavailableException.class);

		MercadoPagoGateway semRede = new MercadoPagoGateway(propriedades(URI.create("http://127.0.0.1:1"),
				FakeMercadoPago.TOKEN), JsonMapper.builder().build());
		assertThatThrownBy(() -> semRede.findPayment("1")).isInstanceOf(PaymentUnavailableException.class);
	}

	@Test
	void assinaturaDaNotificacao() {
		WebhookSignature assinatura = new WebhookSignature(FakeMercadoPago.SEGREDO, Duration.ofMinutes(5));
		Instant agora = Instant.now();
		String requisicao = UUID.randomUUID().toString();
		String cabecalho = assinatura.header(requisicao, "123456", agora.getEpochSecond());

		assertThat(assinatura.valid(cabecalho, requisicao, "123456", agora)).isTrue();
		// Em milissegundos também.
		assertThat(assinatura.valid(assinatura.header(requisicao, "123456", agora.toEpochMilli()), requisicao,
				"123456", agora))
			.isTrue();
		assertThat(assinatura.valid(cabecalho, requisicao, "654321", agora)).isFalse();
		assertThat(assinatura.valid(cabecalho, UUID.randomUUID().toString(), "123456", agora)).isFalse();
		assertThat(assinatura.valid(cabecalho, requisicao, "123456", agora.plus(Duration.ofMinutes(6)))).isFalse();
		assertThat(new WebhookSignature("outro-segredo", Duration.ofMinutes(5)).valid(cabecalho, requisicao, "123456",
				agora))
			.isFalse();
		assertThat(assinatura.valid(null, requisicao, "123456", agora)).isFalse();
		assertThat(assinatura.valid("ts=abc,v1=zz", requisicao, "123456", agora)).isFalse();
		assertThat(assinatura.valid("v1=" + "0".repeat(64), requisicao, "123456", agora)).isFalse();
		assertThat(assinatura.toString()).doesNotContain(FakeMercadoPago.SEGREDO);
	}

	@Test
	void credenciaisNaoAparecemNoToString() {
		PaymentProperties propriedades = propriedades(mercadoPago.url(), FakeMercadoPago.TOKEN);
		assertThat(propriedades.toString()).doesNotContain(FakeMercadoPago.TOKEN).doesNotContain(FakeMercadoPago.SEGREDO);
		PaymentStart inicio = inicio(UUID.randomUUID(), PaymentMethod.PIX, Instant.now());
		assertThat(inicio.toString()).doesNotContain("52998224725").doesNotContain("ana@exemplo.com");
	}

	private static PaymentStart inicio(UUID pedido, PaymentMethod metodo, Instant prazo) {
		return new PaymentStart(pedido, metodo, new BigDecimal("150.00"), "Veridt - pacote Básico", prazo,
				new PaymentStart.Payer("Ana Souza", "ana@exemplo.com", "52998224725"));
	}

	private static PaymentProperties propriedades(URI url, String token) {
		return new PaymentProperties(PaymentProperties.MERCADO_PAGO, false, "http://localhost:3000/creditos/pagamento",
				Duration.ofMinutes(30), Duration.ofHours(24), Duration.ofMinutes(10), Period.ofYears(5), Duration.ofHours(24),
				new PaymentProperties.MercadoPago(url, token, FakeMercadoPago.SEGREDO, WEBHOOK,
						"http://localhost:3000/creditos/pagamento", Duration.ofSeconds(2), Duration.ofMinutes(5)));
	}

}
