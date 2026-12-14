package br.ufba.veridt.credits;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Mercado Pago simulado para os testes (sem rede): cria orders Pix e preferências, guarda os pagamentos e responde
 * às consultas como a API real. Os testes mudam o estado de um pagamento ({@link #pagar}) e tiram o serviço do ar.
 */
public final class FakeMercadoPago implements AutoCloseable {

	public static final String TOKEN = "TEST-token-do-teste";

	public static final String SEGREDO = "segredo-do-webhook";

	private final JsonMapper json = JsonMapper.builder().build();
	private final HttpServer server;
	private final AtomicLong ids = new AtomicLong(1_000_000);
	private final Map<String, Map<String, Object>> payments = new ConcurrentHashMap<>();
	private final Map<String, Map<String, Object>> orders = new ConcurrentHashMap<>();
	private final List<Requisicao> requisicoes = Collections.synchronizedList(new ArrayList<>());
	private volatile boolean foraDoAr;

	public FakeMercadoPago() {
		try {
			server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		server.createContext("/", this::handle);
		server.start();
	}

	public URI url() {
		return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
	}

	public void foraDoAr(boolean foraDoAr) {
		this.foraDoAr = foraDoAr;
	}

	public List<Requisicao> requisicoes() {
		synchronized (requisicoes) {
			return List.copyOf(requisicoes);
		}
	}

	public void limpar() {
		requisicoes.clear();
		foraDoAr = false;
	}

	/**
	 * Cria ou atualiza o pagamento do pedido, como se o cliente tivesse pago (ou o pagamento tivesse sido recusado).
	 *
	 * @return o ID do pagamento no "provedor"
	 */
	public String pagar(UUID pedido, String status, BigDecimal valor) {
		Map<String, Object> order = orderDe(pedido.toString());
		if (order != null) {
			String[] situacao = switch (status) {
				case "approved" -> new String[] { "processed", "accredited" };
				case "rejected" -> new String[] { "failed", "failed" };
				default -> new String[] { "action_required", "waiting_transfer" };
			};
			order.put("status", situacao[0]);
			order.put("status_detail", situacao[1]);
			order.put("total_paid_amount", valor.setScale(2).toPlainString());
			return String.valueOf(order.get("id"));
		}
		String id = payments.values()
			.stream()
			.filter(payment -> pedido.toString().equals(payment.get("external_reference")))
			.map(payment -> String.valueOf(payment.get("id")))
			.findFirst()
			.orElseGet(() -> String.valueOf(ids.incrementAndGet()));
		Map<String, Object> payment = new LinkedHashMap<>();
		payment.put("id", Long.parseLong(id));
		payment.put("status", status);
		payment.put("external_reference", pedido.toString());
		payment.put("transaction_amount", valor);
		payments.put(id, payment);
		return id;
	}

	private void handle(HttpExchange exchange) throws IOException {
		byte[] corpo = exchange.getRequestBody().readAllBytes();
		String caminho = exchange.getRequestURI().getPath();
		String consulta = exchange.getRequestURI().getRawQuery();
		requisicoes.add(new Requisicao(exchange.getRequestMethod(), caminho, consulta,
				exchange.getRequestHeaders().getFirst("Authorization"),
				exchange.getRequestHeaders().getFirst("X-Idempotency-Key"),
				corpo.length == 0 ? null : json.readTree(corpo)));
		if (foraDoAr) {
			responder(exchange, 500, Map.of("message", "internal_error"));
			return;
		}
		if (!("Bearer " + TOKEN).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
			responder(exchange, 401, Map.of("message", "invalid access token"));
			return;
		}
		String metodo = exchange.getRequestMethod();
		if (metodo.equals("POST") && caminho.equals("/v1/orders")) {
			JsonNode pedido = json.readTree(corpo);
			String id = "ORD" + ids.incrementAndGet();
			Map<String, Object> order = new ConcurrentHashMap<>();
			order.put("id", id);
			order.put("external_reference", pedido.path("external_reference").asString());
			order.put("total_amount", pedido.path("total_amount").asString());
			order.put("status", "action_required");
			order.put("status_detail", "waiting_transfer");
			order.put("transactions", Map.of("payments", List.of(Map.of("payment_method",
					Map.of("qr_code", "00020126PIX-SIMULADO-" + id, "qr_code_base64", "iVBORw0KGgo=")))));
			orders.put(id, order);
			responder(exchange, 201, order);
		}
		else if (metodo.equals("GET") && caminho.equals("/v1/orders")) {
			Map<String, Object> order = orderDe(referencia(consulta));
			responder(exchange, 200, Map.of("data", order == null ? List.of() : List.of(order)));
		}
		else if (metodo.equals("GET") && caminho.startsWith("/v1/orders/")) {
			Map<String, Object> order = orders.get(caminho.substring("/v1/orders/".length()));
			responder(exchange, order == null ? 404 : 200, order == null ? Map.of("message", "not found") : order);
		}
		else if (metodo.equals("POST") && caminho.equals("/checkout/preferences")) {
			String id = "pref-" + ids.incrementAndGet();
			responder(exchange, 201, Map.of("id", id, "init_point", "https://mercadopago.simulado/checkout/" + id));
		}
		else if (metodo.equals("GET") && caminho.equals("/v1/payments/search")) {
			String referencia = referencia(consulta);
			List<Map<String, Object>> resultados = payments.values()
				.stream()
				.filter(payment -> referencia.equals(payment.get("external_reference")))
				.toList();
			responder(exchange, 200, Map.of("results", resultados));
		}
		else if (metodo.equals("GET") && caminho.startsWith("/v1/payments/")) {
			Map<String, Object> payment = payments.get(caminho.substring("/v1/payments/".length()));
			responder(exchange, payment == null ? 404 : 200, payment == null ? Map.of("message", "not found") : payment);
		}
		else {
			responder(exchange, 404, Map.of("message", "not found"));
		}
	}

	private static String referencia(String consulta) {
		return consulta == null ? "" : consulta.replaceAll(".*external_reference=([^&]*).*", "$1");
	}

	private Map<String, Object> orderDe(String pedido) {
		return orders.values()
			.stream()
			.filter(order -> pedido.equals(order.get("external_reference")))
			.findFirst()
			.orElse(null);
	}

	private void responder(HttpExchange exchange, int status, Object corpo) throws IOException {
		byte[] bytes = json.writeValueAsString(corpo).getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().add("Content-Type", "application/json");
		exchange.sendResponseHeaders(status, bytes.length);
		exchange.getResponseBody().write(bytes);
		exchange.close();
	}

	@Override
	public void close() {
		server.stop(0);
	}

	public record Requisicao(String metodo, String caminho, String consulta, String autorizacao,
			String chaveIdempotencia, JsonNode corpo) {
	}

}
