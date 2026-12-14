package br.ufba.veridt.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import br.ufba.veridt.TestcontainersConfiguration;
import br.ufba.veridt.notification.internal.sender.EmailSender;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import jakarta.servlet.http.Cookie;
import tools.jackson.databind.json.JsonMapper;

/** Organização ativa na sessão, troca rápida e permissão por rota (ORG-03), com login real. */
@SpringBootTest
@AutoConfigureMockMvc
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import(TestcontainersConfiguration.class)
class OrganizationWebTests {

	private static final String SENHA = "Senha#Forte1";
	private static final String ORGANIZACOES = "/api/organizations";
	private static final String ATIVA = "/api/organizations/active";

	@MockitoBean
	private EmailSender emailSender;

	private final MockMvc mvc;
	private final JsonMapper json;
	private final JdbcTemplate jdbc;

	OrganizationWebTests(MockMvc mvc, JsonMapper json, @Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate jdbc) {
		this.mvc = mvc;
		this.json = json;
		this.jdbc = jdbc;
	}

	@Test
	void loginEntraNaOrganizacaoPessoalQuandoEAUnica() throws Exception {
		String email = cadastrar();
		Cookie sessao = login(email);

		mvc.perform(get(ORGANIZACOES).cookie(sessao))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].type").value("PESSOAL"))
			.andExpect(jsonPath("$[0].name").doesNotExist())
			.andExpect(jsonPath("$[0].role").value("ADMINISTRADOR"))
			.andExpect(jsonPath("$[0].active").value(true));
		mvc.perform(get("/api/records").cookie(sessao)).andExpect(status().isOk());
	}

	@Test
	void membroConsultaTrocaParaOEscritorioConsultaMasNaoCompra() throws Exception {
		String email = cadastrar();
		UUID escritorio = escritorioCom(usuario(email), "CONSULTA");
		Cookie sessao = login(email);

		mvc.perform(trocar(escritorio.toString()).cookie(sessao))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(escritorio.toString()))
			.andExpect(jsonPath("$.type").value("ESCRITORIO"))
			.andExpect(jsonPath("$.role").value("CONSULTA"))
			.andExpect(jsonPath("$.active").value(true));

		mvc.perform(get("/api/records").cookie(sessao)).andExpect(status().isOk());
		mvc.perform(post("/api/credits/purchases").cookie(sessao).with(csrfDaSpa())
			.contentType(MediaType.APPLICATION_JSON)
			.content("{}"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("PERMISSAO_NEGADA"));
		assertThat(jdbc.queryForList("SELECT operacao FROM auditoria WHERE recurso_id = ? AND usuario_id = ?",
				String.class, escritorio, usuario(email)))
			.containsExactly("TROCA_ORGANIZACAO_ATIVA");
	}

	@Test
	void trocarParaOrganizacaoDeOutroOuInexistenteDa404() throws Exception {
		String ana = cadastrar();
		String bruno = cadastrar();
		UUID escritorioDoBruno = escritorioCom(usuario(bruno), "ADMINISTRADOR");
		Cookie sessao = login(ana);

		for (String id : new String[] { escritorioDoBruno.toString(), UUID.randomUUID().toString(), "nao-e-uuid" }) {
			mvc.perform(trocar(id).cookie(sessao))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("ORGANIZACAO_NAO_ENCONTRADA"));
		}
		mvc.perform(get(ORGANIZACOES).cookie(sessao)).andExpect(jsonPath("$[0].type").value("PESSOAL"));
	}

	@Test
	void proximoLoginVoltaNaUltimaOrganizacaoUsada() throws Exception {
		String email = cadastrar();
		UUID escritorio = escritorioCom(usuario(email), "REGISTRADOR");
		Cookie primeira = login(email);
		mvc.perform(trocar(escritorio.toString()).cookie(primeira)).andExpect(status().isOk());
		mvc.perform(post("/api/auth/logout").cookie(primeira).with(csrfDaSpa())).andExpect(status().isNoContent());

		Cookie segunda = login(email);

		mvc.perform(get(ORGANIZACOES).cookie(segunda))
			.andExpect(jsonPath("$[0].id").value(escritorio.toString()))
			.andExpect(jsonPath("$[0].active").value(true))
			.andExpect(jsonPath("$[1].type").value("PESSOAL"))
			.andExpect(jsonPath("$[1].active").value(false));
	}

	@Test
	void sessaoSemOrganizacaoGuardadaRecebeAPadraoNaProximaRequisicao() throws Exception {
		String email = cadastrar();
		Cookie sessao = login(email);
		// Simula uma sessão aberta antes desta versão, que não tinha a organização ativa.
		assertThat(jdbc.update("DELETE FROM spring_session_attributes WHERE attribute_name = ?",
				OrganizationContext.SESSION_ATTRIBUTE))
			.isPositive();

		mvc.perform(get("/api/records").cookie(sessao)).andExpect(status().isOk());

		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM spring_session_attributes WHERE attribute_name = ?",
				Integer.class, OrganizationContext.SESSION_ATTRIBUTE))
			.isPositive();
	}

	// ORG-08: criar escritório

	@Test
	void usuarioCriaEscritorioEViraOUnicoAdministrador() throws Exception {
		String email = cadastrar();
		Cookie sessao = login(email);

		MvcResult criado = mvc.perform(post(ORGANIZACOES).cookie(sessao).with(csrfDaSpa())
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(Map.of("name", " Lima Advogados ", "type", "ESCRITORIO"))))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.type").value("ESCRITORIO"))
			.andExpect(jsonPath("$.name").value("Lima Advogados"))
			.andExpect(jsonPath("$.role").value("ADMINISTRADOR"))
			.andExpect(jsonPath("$.active").value(false))
			.andReturn();
		UUID id = UUID.fromString(json.readTree(criado.getResponse().getContentAsString()).path("id").asString());

		assertThat(jdbc.queryForList("SELECT usuario_id FROM membro_organizacao WHERE organizacao_id = ?", UUID.class,
				id)).containsExactly(usuario(email));
		mvc.perform(get(ORGANIZACOES).cookie(sessao)).andExpect(jsonPath("$.length()").value(2));
		mvc.perform(trocar(id.toString()).cookie(sessao)).andExpect(status().isOk());
		assertThat(jdbc.queryForList("SELECT operacao FROM auditoria WHERE recurso_id = ?", String.class, id))
			.contains("ORGANIZACAO_CRIADA");
	}

	@Test
	void pelaRotaSoSeCriaEscritorio() throws Exception {
		Cookie sessao = login(cadastrar());
		for (String tipo : new String[] { "INSTITUICAO_PUBLICA", "PESSOAL", "QUALQUER" }) {
			mvc.perform(post(ORGANIZACOES).cookie(sessao).with(csrfDaSpa())
				.contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(Map.of("name", "Prefeitura", "type", tipo))))
				.andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.code").value("TIPO_DE_ORGANIZACAO_INVALIDO"));
		}
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM organizacao WHERE nome = 'Prefeitura'", Integer.class))
			.isZero();
	}

	// ORG-09: organização da tela

	@Test
	void escritaComOutraOrganizacaoNaTelaERecusadaSemGravar() throws Exception {
		String email = cadastrar();
		String bruno = cadastrar();
		UUID escritorio = escritorioCom(usuario(email), "ADMINISTRADOR");
		Cookie sessao = login(email);
		mvc.perform(trocar(escritorio.toString()).cookie(sessao)).andExpect(status().isOk());
		UUID pessoal = jdbc.queryForObject("SELECT id FROM organizacao WHERE usuario_pessoal_id = ?", UUID.class,
				usuario(email));
		// Outra aba ainda mostra a organização pessoal.
		mvc.perform(post("/api/organizations/active/invitations").cookie(sessao).with(csrfDaSpa())
			.header("X-Organizacao-Id", pessoal.toString())
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(Map.of("email", bruno, "role", "CONSULTA"))))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("ORGANIZACAO_ATIVA_ALTERADA"));
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM convite_organizacao WHERE organizacao_id IN (?, ?)",
				Integer.class, escritorio, pessoal)).isZero();

		mvc.perform(post("/api/organizations/active/invitations").cookie(sessao).with(csrfDaSpa())
			.header("X-Organizacao-Id", escritorio.toString())
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(Map.of("email", bruno, "role", "CONSULTA"))))
			.andExpect(status().isCreated());
		// Leitura não exige o cabeçalho.
		mvc.perform(get("/api/organizations/active/invitations").cookie(sessao)).andExpect(status().isOk());
	}

	@Test
	void semLoginContinua401AntesDaPermissao() throws Exception {
		mvc.perform(get(ORGANIZACOES))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("NAO_AUTENTICADO"));
	}

	private String cadastrar() throws Exception {
		String email = UUID.randomUUID() + "@exemplo.com";
		Map<String, Object> corpo = Map.of("fullName", "Ana Souza", "email", email, "password", SENHA, "cpf", cpf(),
				"type", "COMUM");
		mvc.perform(post("/api/auth/register").with(csrfDaSpa())
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(corpo)))
			.andExpect(status().isCreated());
		jdbc.update("UPDATE usuario SET email_confirmado_em = now() WHERE email = ?", email);
		return email;
	}

	/** O Spring Session guarda a sessão no banco e a identifica pelo cookie {@code SESSION}. */
	private Cookie login(String email) throws Exception {
		MvcResult resultado = mvc.perform(post("/api/auth/login").with(csrfDaSpa())
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(Map.of("email", email, "password", SENHA))))
			.andExpect(status().isNoContent())
			.andReturn();
		String cabecalho = resultado.getResponse().getHeaders("Set-Cookie").stream()
			.filter(valor -> valor.startsWith("SESSION="))
			.findFirst()
			.orElseThrow(() -> new AssertionError("Cookie SESSION ausente"));
		return new Cookie("SESSION", cabecalho.substring("SESSION=".length(), cabecalho.indexOf(';')));
	}

	private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder trocar(String id)
			throws Exception {
		return put(ATIVA).with(csrfDaSpa())
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(Map.of("organizationId", id)));
	}

	private UUID usuario(String email) {
		return jdbc.queryForObject("SELECT id FROM usuario WHERE email = ?", UUID.class, email);
	}

	/** Escritório com um administrador próprio e o usuário no papel pedido. */
	private UUID escritorioCom(UUID usuario, String papel) throws Exception {
		String adminEmail = cadastrar();
		UUID admin = usuario(adminEmail);
		UUID id = UUID.randomUUID();
		jdbc.execute((java.sql.Connection conexao) -> {
			conexao.setAutoCommit(false);
			try (var org = conexao.prepareStatement(
					"INSERT INTO organizacao (id, tipo, nome, criado_em) VALUES (?, 'ESCRITORIO', 'Silva & Souza', now())");
					var membro = conexao.prepareStatement("INSERT INTO membro_organizacao "
							+ "(id, organizacao_id, usuario_id, papel, entrou_em) VALUES (?, ?, ?, ?, now())")) {
				org.setObject(1, id);
				org.executeUpdate();
				for (Object[] linha : new Object[][] { { admin, "ADMINISTRADOR" }, { usuario, papel } }) {
					membro.setObject(1, UUID.randomUUID());
					membro.setObject(2, id);
					membro.setObject(3, linha[0]);
					membro.setString(4, (String) linha[1]);
					membro.executeUpdate();
				}
				conexao.commit();
			}
			finally {
				conexao.setAutoCommit(true);
			}
			return null;
		});
		return id;
	}

	/** Token no cookie e no cabeçalho, como a SPA (o {@code csrf()} do Spring contamina outros testes). */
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

}
