package br.ufba.veridt.credits.internal.gateway;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import br.ufba.veridt.credits.internal.config.PaymentProperties;
import br.ufba.veridt.credits.internal.domain.PaymentMethod;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Mercado Pago (CRE-04, P9) pela API REST, sem SDK:
 * <ul>
 * <li>Pix: {@code POST /v1/payments} com {@code payment_method_id=pix}; devolve o QR Code e o copia-e-cola;</li>
 * <li>cartão: {@code POST /checkout/preferences} (Checkout Pro); devolve o endereço do checkout;</li>
 * <li>consulta: {@code GET /v1/payments/{id}} (webhook) e {@code GET /v1/payments/search} pela referência externa
 * (reconciliação).</li>
 * </ul>
 * A referência externa de toda cobrança é o ID do pedido, e o ID do pedido também é a chave de idempotência do Mercado
 * Pago: repetir a criação não cobra duas vezes. Erros e falhas de rede viram {@link PaymentUnavailableException}; o
 * log só leva o código HTTP, nunca o corpo (tem dados do pagador) nem a credencial.
 */
@Component
@ConditionalOnProperty(name = "veridt.payment.provider", havingValue = PaymentProperties.MERCADO_PAGO)
public class MercadoPagoGateway implements PaymentGateway {

	private static final Logger log = LoggerFactory.getLogger(MercadoPagoGateway.class);

	/** O Mercado Pago pede milissegundos e deslocamento ({@code 2026-12-07T10:00:00.000+00:00}). */
	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSxxx");

	private final PaymentProperties.MercadoPago properties;
	private final String baseUrl;
	private final JsonMapper json;
	private final HttpClient http;

	public MercadoPagoGateway(PaymentProperties properties, JsonMapper json) {
		this.properties = properties.mercadopago();
		this.baseUrl = this.properties.baseUrl().toString().replaceAll("/+$", "");
		this.json = json;
		this.http = HttpClient.newBuilder()
			.connectTimeout(this.properties.timeout())
			.followRedirects(HttpClient.Redirect.NEVER)
			.build();
	}

	@Override
	public PaymentSession start(PaymentStart request) {
		return request.method() == PaymentMethod.PIX ? pix(request) : checkout(request);
	}

	private PaymentSession pix(PaymentStart request) {
		Map<String, Object> payer = new LinkedHashMap<>();
		payer.put("email", request.payer().email());
		payer.put("first_name", request.payer().fullName());
		payer.put("identification", Map.of("type", "CPF", "number", request.payer().cpf()));
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("transaction_amount", request.amount());
		body.put("description", request.description());
		body.put("payment_method_id", "pix");
		body.put("external_reference", request.purchaseId().toString());
		body.put("notification_url", properties.notificationUrl());
		body.put("date_of_expiration", date(request.expiresAt()));
		body.put("payer", payer);
		JsonNode payment = post("/v1/payments", request.purchaseId(), body);
		JsonNode data = payment.path("point_of_interaction").path("transaction_data");
		String qrCode = data.path("qr_code").asString("");
		String qrCodeImage = data.path("qr_code_base64").asString("");
		String id = payment.path("id").asString("");
		if (id.isEmpty() || qrCode.isEmpty()) {
			log.warn("Mercado Pago respondeu ao Pix do pedido {} sem ID ou sem QR Code", request.purchaseId());
			throw new PaymentUnavailableException();
		}
		return new PaymentSession(id, null, new PaymentSession.PixCharge(
				qrCodeImage.isEmpty() ? null : "data:image/png;base64," + qrCodeImage, qrCode, request.expiresAt()));
	}

	private PaymentSession checkout(PaymentStart request) {
		String back = properties.returnUrl().replaceAll("/+$", "") + "/" + request.purchaseId();
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("id", request.purchaseId().toString());
		item.put("title", request.description());
		item.put("quantity", 1);
		item.put("currency_id", "BRL");
		item.put("unit_price", request.amount());
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("items", List.of(item));
		body.put("payer", Map.of("email", request.payer().email(), "name", request.payer().fullName()));
		body.put("external_reference", request.purchaseId().toString());
		body.put("notification_url", properties.notificationUrl());
		body.put("back_urls", Map.of("success", back, "failure", back, "pending", back));
		// O Mercado Pago recusa (400) o retorno automático para endereços que não são HTTPS, como o localhost.
		if (back.startsWith("https://")) {
			body.put("auto_return", "approved");
		}
		body.put("expires", true);
		body.put("expiration_date_to", date(request.expiresAt()));
		JsonNode preference = post("/checkout/preferences", request.purchaseId(), body);
		String id = preference.path("id").asString("");
		String url = preference.path("init_point").asString("");
		if (id.isEmpty() || url.isEmpty()) {
			log.warn("Mercado Pago respondeu ao checkout do pedido {} sem ID ou sem endereço", request.purchaseId());
			throw new PaymentUnavailableException();
		}
		return new PaymentSession(id, url, null);
	}

	@Override
	public Optional<ProviderPayment> findPayment(String providerPaymentId) {
		if (!providerPaymentId.matches("[0-9]{1,30}")) {
			return Optional.empty();
		}
		return get("/v1/payments/" + providerPaymentId).map(this::payment);
	}

	@Override
	public Optional<ProviderPayment> findByPurchase(UUID purchaseId) {
		String reference = URLEncoder.encode(purchaseId.toString(), StandardCharsets.UTF_8);
		return get("/v1/payments/search?sort=date_created&criteria=desc&external_reference=" + reference)
			.flatMap(page -> page.path("results").valueStream().map(this::payment).reduce(MercadoPagoGateway::best));
	}

	/** Entre vários pagamentos do mesmo pedido (uma tentativa recusada e outra aprovada), vale o aprovado. */
	private static ProviderPayment best(ProviderPayment first, ProviderPayment other) {
		if (first.state() == ProviderPaymentState.APROVADO) {
			return first;
		}
		return other.state() == ProviderPaymentState.APROVADO ? other : first;
	}

	private ProviderPayment payment(JsonNode node) {
		return new ProviderPayment(node.path("id").asString(), purchase(node.path("external_reference").asString("")),
				state(node.path("status").asString("")), amount(node.path("transaction_amount")));
	}

	private static UUID purchase(String reference) {
		try {
			return UUID.fromString(reference);
		}
		catch (IllegalArgumentException ex) {
			return null;
		}
	}

	/** Estornado ou contestado depois de aprovado não desfaz créditos: o pedido já decidido não muda. */
	static ProviderPaymentState state(String status) {
		return switch (status) {
			case "approved" -> ProviderPaymentState.APROVADO;
			case "rejected", "cancelled", "refunded", "charged_back" -> ProviderPaymentState.RECUSADO;
			default -> ProviderPaymentState.PENDENTE;
		};
	}

	private static BigDecimal amount(JsonNode node) {
		return node.isNumber() ? node.decimalValue() : null;
	}

	private static String date(Instant instant) {
		return DATE.format(instant.truncatedTo(ChronoUnit.MILLIS).atOffset(ZoneOffset.UTC));
	}

	private JsonNode post(String path, UUID purchaseId, Map<String, Object> body) {
		HttpRequest request = request(path).header("Content-Type", "application/json")
			.header("X-Idempotency-Key", purchaseId.toString())
			.POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)))
			.build();
		HttpResponse<byte[]> response = send(request);
		if (response.statusCode() / 100 != 2) {
			log.warn("Mercado Pago recusou {} do pedido {}: HTTP {}", path, purchaseId, response.statusCode());
			throw new PaymentUnavailableException();
		}
		return read(response.body());
	}

	private Optional<JsonNode> get(String pathAndQuery) {
		HttpResponse<byte[]> response = send(request(pathAndQuery).GET().build());
		if (response.statusCode() == 404) {
			return Optional.empty();
		}
		if (response.statusCode() / 100 != 2) {
			log.warn("Consulta ao Mercado Pago falhou: HTTP {}", response.statusCode());
			throw new PaymentUnavailableException();
		}
		return Optional.of(read(response.body()));
	}

	private HttpRequest.Builder request(String pathAndQuery) {
		return HttpRequest.newBuilder(URI.create(baseUrl + pathAndQuery))
			.timeout(properties.timeout())
			.header("Authorization", "Bearer " + properties.accessToken())
			.header("Accept", "application/json");
	}

	private HttpResponse<byte[]> send(HttpRequest request) {
		try {
			return http.send(request, HttpResponse.BodyHandlers.ofByteArray());
		}
		catch (IOException ex) {
			log.warn("Mercado Pago fora do ar: {}", ex.getClass().getSimpleName());
			throw new PaymentUnavailableException();
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new PaymentUnavailableException();
		}
	}

	private JsonNode read(byte[] body) {
		try {
			return json.readTree(body);
		}
		catch (JacksonException ex) {
			log.warn("Mercado Pago respondeu com JSON inválido");
			throw new PaymentUnavailableException();
		}
	}

	@Override
	public String toString() {
		return "MercadoPagoGateway[" + baseUrl + "]";
	}

}
