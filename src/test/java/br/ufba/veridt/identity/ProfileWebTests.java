package br.ufba.veridt.identity;

import static br.ufba.veridt.identity.TestData.oab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import br.ufba.veridt.TestcontainersConfiguration;
import br.ufba.veridt.identity.internal.domain.OabRegistrationType;
import br.ufba.veridt.identity.internal.dto.OabRegistrationRequest;
import br.ufba.veridt.notification.internal.sender.EmailSender;
import br.ufba.veridt.shared.ratelimit.AttemptLimiter;
import br.ufba.veridt.shared.session.ResponsiblePerson;
import br.ufba.veridt.shared.validation.Uf;
import jakarta.servlet.http.Cookie;
import tools.jackson.databind.json.JsonMapper;

/** Edição do perfil pelo próprio usuário (nome, senha e inscrições na OAB), pela cadeia real de filtros. */
@SpringBootTest
@AutoConfigureMockMvc
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import(TestcontainersConfiguration.class)
class ProfileWebTests {

	private static final String EMAIL = "ana@exemplo.com";
	private static final String NOVA_SENHA = "Nova#Senha2";
	private static final String ADVOGADO = "bruno@exemplo.com";

	record Linha(String operacao, String resultado, String detalhe) {
	}

	@MockitoBean
	private EmailSender emailSender;

	private final MockMvc mvc;
	private final JsonMapper json;
	private final JdbcTemplate dono;
	private final AttemptLimiter limiter;
	private OffsetDateTime inicio;

	ProfileWebTests(MockMvc mvc, JsonMapper json, @Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate dono,
			AttemptLimiter limiter) {
		this.mvc = mvc;
		this.json = json;
		this.dono = dono;
		this.limiter = limiter;
	}

	@BeforeEach
	void cadastrar() throws Exception {
		dono.update("DELETE FROM event_publication");
		dono.update("DELETE FROM spring_session");
		dono.update("DELETE FROM token_recuperacao_senha");
		dono.update("DELETE FROM usuario");
		limiter.clear();
		mvc.perform(comCorpo(post("/api/auth/register"), TestData.comum(EMAIL, TestData.cpf("529982247"))))
			.andExpect(status().isCreated());
		TestData.confirmarEmail(dono, EMAIL);
		inicio = OffsetDateTime.now(ZoneOffset.UTC);
	}

	// Nome

	@Test
	void alterarONomeDevolveOPerfilAtualizado() throws Exception {
		Cookie sessao = login(TestData.SENHA);

		alterarNome(sessao, "  Ana Maria Souza ").andExpect(status().isOk())
			.andExpect(jsonPath("$.fullName").value("Ana Maria Souza"))
			.andExpect(jsonPath("$.email").value(EMAIL))
			.andExpect(jsonPath("$.cpfMasked").value("***.982.247-**"));

		mvc.perform(get("/api/me").cookie(sessao))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.fullName").value("Ana Maria Souza"));
		assertThat(linhas()).containsExactly(new Linha("LOGIN", "SUCESSO", null),
				new Linha("ALTERACAO_PERFIL", "SUCESSO", null));
	}

	/** P5: a outra sessão perde a cópia antiga do responsável e a recebe, com o nome novo, no acesso seguinte. */
	@Test
	void alterarONomeRefazACopiaDoResponsavelNasSessoes() throws Exception {
		Cookie primeira = login(TestData.SENHA);
		Cookie segunda = login(TestData.SENHA);
		assertThat(copiasDoResponsavel()).isEqualTo(2);

		alterarNome(primeira, "Ana Maria Souza").andExpect(status().isOk());

		assertThat(copiasDoResponsavel()).isEqualTo(1);
		mvc.perform(get("/api/me").cookie(segunda)).andExpect(status().isOk());
		assertThat(copiasDoResponsavel()).isEqualTo(2);
	}

	@Test
	void nomeEmBrancoOuLongoDemaisRetorna400() throws Exception {
		Cookie sessao = login(TestData.SENHA);

		alterarNome(sessao, "   ").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("fullName"));
		alterarNome(sessao, "a".repeat(151)).andExpect(status().isBadRequest());
	}

	@Test
	void semSessaoRetorna401() throws Exception {
		mvc.perform(comCorpo(patch("/api/me"), Map.of("fullName", "Ana"))).andExpect(status().isUnauthorized());
		mvc.perform(comCorpo(put("/api/me/password"),
				Map.of("currentPassword", TestData.SENHA, "newPassword", NOVA_SENHA)))
			.andExpect(status().isUnauthorized());
	}

	// Senha

	@Test
	void trocarASenhaMantemEstaSessaoComOutroIdEEncerraAsDemais() throws Exception {
		Cookie outra = login(TestData.SENHA);
		Cookie sessao = login(TestData.SENHA);

		MvcResult troca = trocarSenha(sessao, TestData.SENHA, NOVA_SENHA).andExpect(status().isNoContent())
			.andReturn();
		Cookie renovada = cookieDeSessao(troca);

		assertThat(renovada.getValue()).isNotEqualTo(sessao.getValue());
		mvc.perform(get("/api/me").cookie(renovada)).andExpect(status().isOk());
		mvc.perform(get("/api/me").cookie(outra)).andExpect(status().isUnauthorized());
		requisicaoDeLogin(TestData.SENHA).andExpect(status().isUnauthorized());
		requisicaoDeLogin(NOVA_SENHA).andExpect(status().isNoContent());
		assertThat(linhas()).contains(new Linha("ALTERACAO_SENHA", "SUCESSO", null));
	}

	@Test
	void senhaAtualErradaRetorna422SemTrocarNemEncerrarASessao() throws Exception {
		Cookie sessao = login(TestData.SENHA);

		trocarSenha(sessao, "Errada#Senha9", NOVA_SENHA).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.code").value("SENHA_ATUAL_INCORRETA"));

		mvc.perform(get("/api/me").cookie(sessao)).andExpect(status().isOk());
		requisicaoDeLogin(TestData.SENHA).andExpect(status().isNoContent());
		assertThat(linhas()).contains(new Linha("ALTERACAO_SENHA", "FALHA", "SENHA_ATUAL_INCORRETA"));
	}

	@Test
	void senhasAtuaisErradasBloqueiamATrocaAteComASenhaCerta() throws Exception {
		Cookie sessao = login(TestData.SENHA);
		for (int i = 0; i < 5; i++) {
			trocarSenha(sessao, "Errada#Senha9", NOVA_SENHA).andExpect(status().isUnprocessableContent());
		}

		trocarSenha(sessao, TestData.SENHA, NOVA_SENHA).andExpect(status().isTooManyRequests())
			.andExpect(header().exists("Retry-After"))
			.andExpect(jsonPath("$.code").value("MUITAS_TENTATIVAS"));
		requisicaoDeLogin(TestData.SENHA).andExpect(status().isNoContent());
	}

	@Test
	void novaSenhaFracaRetorna400() throws Exception {
		Cookie sessao = login(TestData.SENHA);

		trocarSenha(sessao, TestData.SENHA, "fraca").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("newPassword"));
	}

	@Test
	void trocaSemCsrfRetorna403() throws Exception {
		Cookie sessao = login(TestData.SENHA);

		mvc.perform(put("/api/me/password").cookie(sessao)
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(Map.of("currentPassword", TestData.SENHA, "newPassword", NOVA_SENHA))))
			.andExpect(status().isForbidden());
	}

	// Inscrições na OAB

	/** Transferência: a principal passa a ser a de SP, e a da BA vira suplementar, na mesma requisição. */
	@Test
	void advogadoTrocaAPrincipalEGuardaAAntigaComoSuplementar() throws Exception {
		Cookie sessao = loginDoAdvogado(oab("12345", Uf.BA, OabRegistrationType.PRINCIPAL));

		alterarInscricoes(sessao, oab("54321", Uf.SP, OabRegistrationType.PRINCIPAL),
				oab("12345", Uf.BA, OabRegistrationType.SUPLEMENTAR))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.oabRegistrations", hasSize(2)))
			.andExpect(jsonPath("$.oabRegistrations[*].state", containsInAnyOrder("SP", "BA")))
			.andExpect(jsonPath("$.oabRegistrations[?(@.type == 'PRINCIPAL')].number", containsInAnyOrder("54321")));

		mvc.perform(get("/api/me").cookie(sessao)).andExpect(jsonPath("$.oabRegistrations", hasSize(2)));
		assertThat(linhas()).contains(new Linha("ALTERACAO_INSCRICOES_OAB", "SUCESSO", null));
	}

	@Test
	void mesmaInscricaoComZerosAEsquerdaContinuaComoEstava() throws Exception {
		Cookie sessao = loginDoAdvogado(oab("12345", Uf.BA, OabRegistrationType.PRINCIPAL));
		UUID antes = idDaInscricao("12345");

		alterarInscricoes(sessao, oab("012345", Uf.BA, OabRegistrationType.PRINCIPAL),
				oab("777", Uf.SE, OabRegistrationType.SUPLEMENTAR))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.oabRegistrations[*].number", containsInAnyOrder("12345", "777")));

		assertThat(idDaInscricao("12345")).isEqualTo(antes);
	}

	@Test
	void cancelarASuplementarDeixaSoAPrincipal() throws Exception {
		Cookie sessao = loginDoAdvogado(oab("12345", Uf.BA, OabRegistrationType.PRINCIPAL),
				oab("777", Uf.SE, OabRegistrationType.SUPLEMENTAR));

		alterarInscricoes(sessao, oab("12345", Uf.BA, OabRegistrationType.PRINCIPAL)).andExpect(status().isOk())
			.andExpect(jsonPath("$.oabRegistrations[*].number", containsInAnyOrder("12345")));
	}

	@Test
	void listaVaziaDuasPrincipaisOuRepetidasRetornam400() throws Exception {
		Cookie sessao = loginDoAdvogado(oab("12345", Uf.BA, OabRegistrationType.PRINCIPAL));

		alterarInscricoes(sessao).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("oabRegistrations"));
		alterarInscricoes(sessao, oab("1", Uf.BA, OabRegistrationType.PRINCIPAL),
				oab("2", Uf.SP, OabRegistrationType.PRINCIPAL))
			.andExpect(status().isBadRequest());
		alterarInscricoes(sessao, oab("12345", Uf.BA, OabRegistrationType.PRINCIPAL),
				oab("012345", Uf.BA, OabRegistrationType.PRINCIPAL))
			.andExpect(status().isBadRequest());
		alterarInscricoes(sessao, oab("0", Uf.BA, OabRegistrationType.PRINCIPAL)).andExpect(status().isBadRequest());

		assertThat(idDaInscricao("12345")).isNotNull();
	}

	@Test
	void inscricaoDeOutraContaRetorna409SemAlterarNada() throws Exception {
		mvc.perform(comCorpo(post("/api/auth/register"), TestData.advogado("carla@exemplo.com",
				TestData.cpf("123456789"), oab("99999", Uf.RJ, OabRegistrationType.PRINCIPAL))))
			.andExpect(status().isCreated());
		Cookie sessao = loginDoAdvogado(oab("12345", Uf.BA, OabRegistrationType.PRINCIPAL));

		alterarInscricoes(sessao, oab("99999", Uf.RJ, OabRegistrationType.PRINCIPAL))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("OAB_JA_CADASTRADA"));

		assertThat(idDaInscricao("12345")).isNotNull();
	}

	@Test
	void usuarioComumRetorna422() throws Exception {
		Cookie sessao = login(TestData.SENHA);

		alterarInscricoes(sessao, oab("12345", Uf.BA, OabRegistrationType.PRINCIPAL))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.code").value("INSCRICOES_SO_PARA_ADVOGADO"));
	}

	private Cookie loginDoAdvogado(OabRegistrationRequest... inscricoes) throws Exception {
		mvc.perform(comCorpo(post("/api/auth/register"),
				TestData.advogado(ADVOGADO, TestData.cpf("111444777"), inscricoes)))
			.andExpect(status().isCreated());
		TestData.confirmarEmail(dono, ADVOGADO);
		MvcResult login = mvc
			.perform(comCorpo(post("/api/auth/login"), Map.of("email", ADVOGADO, "password", TestData.SENHA)))
			.andExpect(status().isNoContent())
			.andReturn();
		return cookieDeSessao(login);
	}

	private ResultActions alterarInscricoes(Cookie sessao, OabRegistrationRequest... inscricoes) throws Exception {
		return mvc.perform(comCorpo(put("/api/me/oab-registrations"), Map.of("oabRegistrations", List.of(inscricoes)))
			.cookie(sessao));
	}

	private UUID idDaInscricao(String numero) {
		return dono.query("SELECT id FROM inscricao_oab WHERE numero = ?", (rs, i) -> rs.getObject("id", UUID.class),
				numero).stream().findFirst().orElse(null);
	}

	private ResultActions alterarNome(Cookie sessao, String nome) throws Exception {
		return mvc.perform(comCorpo(patch("/api/me"), Map.of("fullName", nome)).cookie(sessao));
	}

	private ResultActions trocarSenha(Cookie sessao, String atual, String nova) throws Exception {
		return mvc.perform(
				comCorpo(put("/api/me/password"), Map.of("currentPassword", atual, "newPassword", nova)).cookie(sessao));
	}

	private ResultActions requisicaoDeLogin(String senha) throws Exception {
		return mvc.perform(comCorpo(post("/api/auth/login"), Map.of("email", EMAIL, "password", senha)));
	}

	private Cookie login(String senha) throws Exception {
		return cookieDeSessao(requisicaoDeLogin(senha).andExpect(status().isNoContent()).andReturn());
	}

	private MockHttpServletRequestBuilder comCorpo(MockHttpServletRequestBuilder request, Object corpo) {
		return request.with(TestData.csrfDaSpa())
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(corpo));
	}

	/** O Spring Session escreve o cookie direto no cabeçalho {@code Set-Cookie}. */
	private static Cookie cookieDeSessao(MvcResult result) {
		String cabecalho = result.getResponse()
			.getHeaders("Set-Cookie")
			.stream()
			.filter(valor -> valor.startsWith("SESSION="))
			.findFirst()
			.orElseThrow(() -> new AssertionError("Cookie SESSION ausente"));
		return new Cookie("SESSION", cabecalho.substring("SESSION=".length(), cabecalho.indexOf(';')));
	}

	private int copiasDoResponsavel() {
		return dono.queryForObject("SELECT count(*) FROM spring_session_attributes WHERE attribute_name = ?",
				Integer.class, ResponsiblePerson.SESSION_ATTRIBUTE);
	}

	private List<Linha> linhas() {
		return dono.query("SELECT operacao, resultado, detalhe FROM auditoria WHERE ocorrido_em >= ? "
				+ "AND usuario_id IS NOT NULL ORDER BY ocorrido_em",
				(rs, i) -> new Linha(rs.getString("operacao"), rs.getString("resultado"), rs.getString("detalhe")),
				inicio);
	}

}
