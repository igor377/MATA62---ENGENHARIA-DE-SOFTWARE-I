package br.ufba.veridt.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.InetAddress;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;

import br.ufba.veridt.TestcontainersConfiguration;
import br.ufba.veridt.capture.internal.engine.CaptureEngine;
import br.ufba.veridt.capture.internal.engine.FakeCaptureEngine;
import br.ufba.veridt.capture.internal.engine.FakeCaptureEngine.FakeSession;
import br.ufba.veridt.capture.internal.engine.InputEvent;
import br.ufba.veridt.capture.internal.security.UrlGuard;
import br.ufba.veridt.capture.internal.service.CaptureRegistry;
import br.ufba.veridt.credits.CreditLedger;
import br.ufba.veridt.credits.CreditOrigin;
import br.ufba.veridt.notification.internal.sender.EmailSender;
import br.ufba.veridt.storage.FileStorage;
import br.ufba.veridt.storage.InMemoryFileStorage;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Role;
import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Rotas de captura e a captura ao vivo (CAP-07) pela cadeia real de filtros, com login de verdade: a cópia do
 * responsável (P5) vem da sessão. O WebSocket usa o servidor numa porta aleatória e o mesmo cookie {@code SESSION}
 * (as sessões ficam no banco).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@TestPropertySource(properties = { "veridt.capture.engine=FAKE", "veridt.capture.max-concurrent=10",
		"veridt.capture.allowed-origins=http://localhost:3000" })
@Import({ TestcontainersConfiguration.class, CaptureWebTests.TestBeans.class })
class CaptureWebTests {

	private static final Duration ESPERA = Duration.ofSeconds(20);
	private static final String SENHA = "Senha#Forte1";
	private static final String SITE = "https://exemplo.com.br/pagina";
	private static final String ORGANIZACAO_DA_TELA = "X-Organizacao-Id";
	private static final String ORIGEM = "http://localhost:3000";

	@MockitoBean
	EmailSender emailSender;

	@LocalServerPort
	int porta;

	private final MockMvc mvc;
	private final JsonMapper json;
	private final JdbcTemplate jdbc;
	private final CreditLedger ledger;
	private final FakeCaptureEngine engine;
	private final CaptureRegistry registry;
	private final List<UUID> iniciadas = new CopyOnWriteArrayList<>();

	private String ana;
	private Cookie sessaoAna;
	private UUID pessoalAna;

	CaptureWebTests(MockMvc mvc, JsonMapper json, @Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate jdbc,
			CreditLedger ledger, CaptureEngine engine, CaptureRegistry registry) {
		this.mvc = mvc;
		this.json = json;
		this.jdbc = jdbc;
		this.ledger = ledger;
		this.engine = (FakeCaptureEngine) engine;
		this.registry = registry;
	}

	@BeforeEach
	void preparar() throws Exception {
		engine.reset();
		ana = cadastrar();
		sessaoAna = login(ana);
		pessoalAna = pessoal(ana);
	}

	@AfterEach
	void encerrar() {
		for (FakeSession sessao : engine.sessions()) {
			if (!sessao.isClosed()) {
				sessao.crash();
			}
		}
		await().atMost(ESPERA).until(() -> iniciadas.stream().allMatch(id -> registry.find(id).isEmpty()));
	}

	// CAP-02 e CAP-03

	@Test
	void iniciaATelaE202DepoisAMesmaChaveDevolve200() throws Exception {
		creditar(pessoalAna, 5);

		JsonNode criada = iniciar(sessaoAna, pessoalAna, "TELA", SITE, "chave-1", 202);
		JsonNode repetida = iniciar(sessaoAna, pessoalAna, "TELA", SITE, "chave-1", 200);

		assertThat(repetida.path("id").asString()).isEqualTo(criada.path("id").asString());
		assertThat(criada.path("recordId").asString()).isNotBlank();
		assertThat(criada.has("responsibleCpf")).isFalse();
		String id = criada.path("id").asString();
		await().atMost(ESPERA).until(() -> "CONCLUIDA".equals(consultar(sessaoAna, id).path("state").asString()));
		JsonNode final_ = consultar(sessaoAna, id);
		assertThat(final_.path("parts").asInt()).isEqualTo(1);
		assertThat(final_.path("creditsDebited").asInt()).isEqualTo(1);
		// P5: nome e CPF do responsável copiados da sessão para o registro.
		Map<String, Object> registro = jdbc.queryForMap(
				"SELECT responsavel_nome, responsavel_cpf FROM registro WHERE id = ?::uuid",
				criada.path("recordId").asString());
		assertThat(registro.get("responsavel_nome")).isEqualTo("Ana Souza");
		assertThat((String) registro.get("responsavel_cpf")).hasSize(11);
	}

	@Test
	void exigeChaveDeIdempotenciaEAOrganizacaoDaTela() throws Exception {
		creditar(pessoalAna, 5);
		Map<String, String> corpo = Map.of("type", "TELA", "title", "Página", "url", SITE);

		mvc.perform(escrita(post("/api/captures"), sessaoAna, pessoalAna, corpo)).andExpect(status().isBadRequest());
		mvc.perform(post("/api/captures").cookie(sessaoAna)
			.with(csrfDaSpa())
			.header("Idempotency-Key", "sem-tela")
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(corpo)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("ORGANIZACAO_ATIVA_ALTERADA"));
	}

	@Test
	void semSaldoE402EEnderecoInternoE422() throws Exception {
		mvc.perform(escrita(post("/api/captures"), sessaoAna, pessoalAna,
				Map.of("type", "TELA", "title", "Página", "url", SITE))
			.header("Idempotency-Key", "sem-saldo"))
			.andExpect(status().isPaymentRequired())
			.andExpect(jsonPath("$.code").value("SALDO_INSUFICIENTE"));

		creditar(pessoalAna, 5);
		mvc.perform(escrita(post("/api/captures"), sessaoAna, pessoalAna,
				Map.of("type", "TELA", "title", "Página", "url", "http://127.0.0.1:8080/actuator"))
			.header("Idempotency-Key", "interno"))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.code").value("URL_NAO_PERMITIDA"));
		mvc.perform(escrita(post("/api/captures"), sessaoAna, pessoalAna,
				Map.of("type", "TELA", "title", "Página", "url", "file:///etc/passwd"))
			.header("Idempotency-Key", "arquivo"))
			.andExpect(status().isBadRequest());
	}

	@Test
	void consultaNaoCaptura() throws Exception {
		String bruno = cadastrar();
		UUID escritorio = escritorio(Map.of(usuario(ana), "ADMINISTRADOR", usuario(bruno), "CONSULTA"));
		creditar(escritorio, 5);
		Cookie sessaoBruno = loginNa(bruno, escritorio);

		mvc.perform(escrita(post("/api/captures"), sessaoBruno, escritorio,
				Map.of("type", "TELA", "title", "Página", "url", SITE))
			.header("Idempotency-Key", "consulta"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("PERMISSAO_NEGADA"));
	}

	@Test
	void soQuemIniciouVeEParaACaptura() throws Exception {
		String bruno = cadastrar();
		UUID escritorio = escritorio(Map.of(usuario(ana), "ADMINISTRADOR", usuario(bruno), "REGISTRADOR"));
		creditar(escritorio, 10);
		Cookie anaNoEscritorio = loginNa(ana, escritorio);
		Cookie sessaoBruno = loginNa(bruno, escritorio);
		String id = iniciar(anaNoEscritorio, escritorio, "VIDEO", SITE, "video-1", 202).path("id").asString();
		gravando();

		mvc.perform(get("/api/captures/" + id).cookie(sessaoBruno))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("CAPTURA_NAO_ENCONTRADA"));
		mvc.perform(escrita(post("/api/captures/" + id + "/stop"), sessaoBruno, escritorio, null))
			.andExpect(status().isNotFound());
		// Na organização pessoal, a captura do escritório não existe.
		mvc.perform(get("/api/captures/" + id).cookie(sessaoAna)).andExpect(status().isNotFound());
		mvc.perform(get("/api/captures/nao-e-uuid").cookie(anaNoEscritorio)).andExpect(status().isNotFound());

		mvc.perform(escrita(post("/api/captures/" + id + "/stop"), anaNoEscritorio, escritorio, null))
			.andExpect(status().isAccepted());
		await().atMost(ESPERA)
			.until(() -> "CONCLUIDA".equals(consultar(anaNoEscritorio, id).path("state").asString()));
		assertThat(consultar(anaNoEscritorio, id).path("reason").asString()).isEqualTo("PARADA_PELO_USUARIO");
	}

	// CAP-07: captura ao vivo

	@Test
	void aoVivoODonoRecebeQuadrosEControlaANavegacao() throws Exception {
		creditar(pessoalAna, 10);
		String id = iniciar(sessaoAna, pessoalAna, "VIDEO", SITE, "ao-vivo", 202).path("id").asString();
		FakeSession navegador = gravando();
		Cliente cliente = new Cliente();
		WebSocketSession conexao = conectar(id, sessaoAna, ORIGEM, cliente).get(10, TimeUnit.SECONDS);

		byte[] quadro = "jpeg-falso".getBytes(StandardCharsets.UTF_8);
		await().atMost(ESPERA).until(() -> {
			navegador.emitFrame(quadro);
			byte[] recebido = cliente.quadros.poll(200, TimeUnit.MILLISECONDS);
			return recebido != null && Arrays.equals(recebido, quadro);
		});

		conexao.sendMessage(new TextMessage("{\"type\":\"click\",\"x\":10,\"y\":20}"));
		conexao.sendMessage(new TextMessage("{\"type\":\"navigate\",\"url\":\"http://169.254.169.254/\"}"));
		conexao.sendMessage(new TextMessage("não é json"));
		conexao.sendMessage(new TextMessage("{\"type\":\"navigate\",\"url\":\"https://exemplo.com.br/outra\"}"));
		await().atMost(ESPERA).until(() -> navegador.received().size() == 2);
		assertThat(navegador.received()).containsExactly(new InputEvent.Click(10, 20),
				new InputEvent.Navigate("https://exemplo.com.br/outra"));

		mvc.perform(escrita(post("/api/captures/" + id + "/stop"), sessaoAna, pessoalAna, null))
			.andExpect(status().isAccepted());
		assertThat(cliente.fechamento.get(10, TimeUnit.SECONDS).getCode()).isEqualTo(4000);
	}

	@Test
	void aoVivoRecusaOutraOrigemOutroUsuarioESemSessao() throws Exception {
		creditar(pessoalAna, 10);
		String id = iniciar(sessaoAna, pessoalAna, "VIDEO", SITE, "ao-vivo-recusa", 202).path("id").asString();
		gravando();
		Cookie sessaoBruno = login(cadastrar());

		assertThatThrownBy(() -> conectar(id, sessaoAna, "https://malicioso.exemplo", new Cliente()).get(10,
				TimeUnit.SECONDS))
			.hasMessageContaining("403");
		assertThatThrownBy(() -> conectar(id, sessaoBruno, ORIGEM, new Cliente()).get(10, TimeUnit.SECONDS))
			.hasMessageContaining("404");
		assertThatThrownBy(() -> conectar(id, null, ORIGEM, new Cliente()).get(10, TimeUnit.SECONDS))
			.hasMessageContaining("401");
		assertThatThrownBy(
				() -> conectar(UUID.randomUUID().toString(), sessaoAna, ORIGEM, new Cliente()).get(10, TimeUnit.SECONDS))
			.hasMessageContaining("404");
	}

	private CompletableFuture<WebSocketSession> conectar(String id, Cookie sessao, String origem, Cliente cliente) {
		WebSocketHttpHeaders cabecalhos = new WebSocketHttpHeaders();
		cabecalhos.setOrigin(origem);
		if (sessao != null) {
			cabecalhos.add("Cookie", "SESSION=" + sessao.getValue());
		}
		return new StandardWebSocketClient().execute(cliente, cabecalhos,
				URI.create("ws://localhost:" + porta + "/api/captures/" + id + "/live"));
	}

	/** Lado do navegador do usuário: guarda os quadros e o fechamento. */
	static class Cliente extends AbstractWebSocketHandler {

		final BlockingQueue<byte[]> quadros = new LinkedBlockingQueue<>();
		final CompletableFuture<CloseStatus> fechamento = new CompletableFuture<>();

		@Override
		protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) {
			ByteBuffer dados = message.getPayload();
			byte[] copia = new byte[dados.remaining()];
			dados.get(copia);
			quadros.add(copia);
		}

		@Override
		public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
			fechamento.complete(status);
		}

	}

	private JsonNode iniciar(Cookie sessao, UUID organizacao, String tipo, String url, String chave, int esperado)
			throws Exception {
		MvcResult resultado = mvc
			.perform(escrita(post("/api/captures"), sessao, organizacao,
					Map.of("type", tipo, "title", "Página de exemplo", "url", url))
				.header("Idempotency-Key", chave))
			.andExpect(status().is(esperado))
			.andReturn();
		JsonNode corpo = json.readTree(resultado.getResponse().getContentAsString());
		iniciadas.add(UUID.fromString(corpo.path("id").asString()));
		return corpo;
	}

	private JsonNode consultar(Cookie sessao, String id) throws Exception {
		return json.readTree(mvc.perform(get("/api/captures/" + id).cookie(sessao))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString());
	}

	private FakeSession gravando() {
		await().atMost(ESPERA)
			.until(() -> engine.lastSession() != null && engine.lastSession().currentPart() == 1);
		return engine.lastSession();
	}

	private void creditar(UUID organizacao, int creditos) {
		OrganizationContext.runAs(new OrganizationContext(organizacao, Role.ADMINISTRADOR),
				() -> ledger.credit(organizacao, UUID.randomUUID(), creditos, CreditOrigin.COMPRA, null,
						UUID.randomUUID().toString()));
	}

	private String cadastrar() throws Exception {
		String email = UUID.randomUUID() + "@exemplo.com";
		mvc.perform(post("/api/auth/register").with(csrfDaSpa())
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(Map.of("fullName", "Ana Souza", "email", email, "password", SENHA, "cpf",
					cpf(), "type", "COMUM"))))
			.andExpect(status().isCreated());
		jdbc.update("UPDATE usuario SET email_confirmado_em = now() WHERE email = ?", email);
		return email;
	}

	private Cookie login(String email) throws Exception {
		MvcResult resultado = mvc.perform(post("/api/auth/login").with(csrfDaSpa())
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(Map.of("email", email, "password", SENHA))))
			.andExpect(status().isNoContent())
			.andReturn();
		String cabecalho = resultado.getResponse()
			.getHeaders("Set-Cookie")
			.stream()
			.filter(valor -> valor.startsWith("SESSION="))
			.findFirst()
			.orElseThrow(() -> new AssertionError("Cookie SESSION ausente"));
		return new Cookie("SESSION", cabecalho.substring("SESSION=".length(), cabecalho.indexOf(';')));
	}

	private Cookie loginNa(String email, UUID organizacao) throws Exception {
		Cookie sessao = login(email);
		mvc.perform(put("/api/organizations/active").cookie(sessao)
			.with(csrfDaSpa())
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(Map.of("organizationId", organizacao.toString()))))
			.andExpect(status().isOk());
		return sessao;
	}

	private UUID usuario(String email) {
		return jdbc.queryForObject("SELECT id FROM usuario WHERE email = ?", UUID.class, email);
	}

	private UUID pessoal(String email) {
		return jdbc.queryForObject("SELECT id FROM organizacao WHERE usuario_pessoal_id = ?", UUID.class,
				usuario(email));
	}

	/** Escritório com os membros pedidos, numa transação só (a verificação da V9 roda no commit). */
	private UUID escritorio(Map<UUID, String> membros) {
		UUID id = UUID.randomUUID();
		TestcontainersConfiguration.transacaoDoDono(jdbc).executeWithoutResult(status -> {
			jdbc.update("INSERT INTO organizacao (id, tipo, nome, criado_em) VALUES (?, 'ESCRITORIO', 'Silva', now())",
					id);
			membros.forEach((usuario, papel) -> jdbc.update("INSERT INTO membro_organizacao "
					+ "(id, organizacao_id, usuario_id, papel, entrou_em) VALUES (?, ?, ?, ?, now())", UUID.randomUUID(),
					id, usuario, papel));
		});
		return id;
	}

	private MockHttpServletRequestBuilder escrita(MockHttpServletRequestBuilder request, Cookie sessao,
			UUID organizacao, Object corpo) throws Exception {
		request.cookie(sessao).with(csrfDaSpa()).header(ORGANIZACAO_DA_TELA, organizacao.toString());
		if (corpo != null) {
			request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(corpo));
		}
		return request;
	}

	private static RequestPostProcessor csrfDaSpa() {
		return request -> {
			String token = UUID.randomUUID().toString();
			Cookie[] existentes = request.getCookies() == null ? new Cookie[0] : request.getCookies();
			Cookie[] cookies = Arrays.copyOf(existentes, existentes.length + 1);
			cookies[existentes.length] = new Cookie("XSRF-TOKEN", token);
			request.setCookies(cookies);
			request.addHeader("X-XSRF-TOKEN", token);
			return request;
		};
	}

	private static String cpf() {
		String nove = String.format("%09d", ThreadLocalRandom.current().nextInt(1_000_000_000));
		String dez = nove + digito(nove, 9);
		return dez + digito(dez, 10);
	}

	private static int digito(String digitos, int tamanho) {
		int soma = 0;
		for (int i = 0; i < tamanho; i++) {
			soma += (digitos.charAt(i) - '0') * (tamanho + 1 - i);
		}
		int resto = (soma * 10) % 11;
		return resto == 10 ? 0 : resto;
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class TestBeans {

		/** Sem SeaweedFS: o teste não pode depender de um serviço ligado na máquina. */
		@Bean
		@Primary
		FileStorage memoryFileStorage() {
			return new InMemoryFileStorage();
		}

		/** Sem DNS de verdade: nomes resolvem para um endereço público; IPs literais continuam sendo conferidos. */
		@Bean
		@Primary
		UrlGuard.HostResolver publicHostResolver() {
			return host -> host.matches("[0-9.]+") ? new InetAddress[] { InetAddress.getByName(host) }
					: new InetAddress[] { InetAddress.getByName("93.184.216.34") };
		}

	}

}
