package br.ufba.veridt.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import br.ufba.veridt.TestcontainersConfiguration;
import br.ufba.veridt.notification.internal.sender.EmailSender;
import jakarta.servlet.http.Cookie;
import tools.jackson.databind.json.JsonMapper;

/** Convites (ORG-05, P20): convidar, reenviar, revogar e aceitar, com conta ou pelo cadastro. */
@SpringBootTest
@AutoConfigureMockMvc
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import({ TestcontainersConfiguration.class, InvitationTests.Beans.class })
class InvitationTests {

	private static final String CONVITES = "/api/organizations/active/invitations";
	private static final String ACEITAR = "/api/invitations/accept";

	@MockitoBean
	private EmailSender emailSender;

	private final MockMvc mvc;
	private final JsonMapper json;
	private final JdbcTemplate jdbc;
	private final OrganizacaoWebDados dados;
	private final OrganizacaoWebDados.Convites convites;

	private OffsetDateTime inicio;
	private String admin;
	private UUID escritorio;
	private Cookie sessaoDoAdmin;

	InvitationTests(MockMvc mvc, JsonMapper json, @Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate jdbc,
			OrganizacaoWebDados.Convites convites) {
		this.mvc = mvc;
		this.json = json;
		this.jdbc = jdbc;
		this.dados = new OrganizacaoWebDados(mvc, json, jdbc);
		this.convites = convites;
	}

	@BeforeEach
	void preparar() throws Exception {
		inicio = OffsetDateTime.now(ZoneOffset.UTC);
		admin = dados.cadastrar();
		escritorio = dados.escritorio(Map.of(dados.usuario(admin), "ADMINISTRADOR"));
		sessaoDoAdmin = dados.loginNa(admin, escritorio);
	}

	@Test
	void quemTemContaAceitaLogadoEEntraComOPapelConvidado() throws Exception {
		String ana = dados.cadastrar();
		convidar(ana.toUpperCase(), "REGISTRADOR")
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.email").value(ana))
			.andExpect(jsonPath("$.role").value("REGISTRADOR"))
			.andExpect(jsonPath("$.expired").value(false));
		assertThat(convites.recebidos().getLast().type().sensitive()).isTrue();
		assertThat(convites.recebidos().getLast().parameters()).containsEntry("organizacao", "Silva & Souza")
			.containsEntry("papel", "Registrador")
			.containsEntry("validadeDias", "7");
		String token = convites.tokenPara(ana);
		Cookie sessaoDaAna = dados.login(ana);

		aceitar(sessaoDaAna, token).andExpect(status().isOk())
			.andExpect(jsonPath("$.organizationId").value(escritorio.toString()));

		assertThat(dados.papel(escritorio, dados.usuario(ana))).isEqualTo("REGISTRADOR");
		mvc.perform(get("/api/organizations").cookie(sessaoDaAna)).andExpect(jsonPath("$.length()").value(2));
		aceitar(sessaoDaAna, token).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.code").value("CONVITE_INVALIDO"));
		mvc.perform(get(CONVITES).cookie(sessaoDoAdmin)).andExpect(jsonPath("$.length()").value(0));
		assertThat(operacoes()).contains("CONVITE_ENVIADO", "CONVITE_ACEITO");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM auditoria WHERE ocorrido_em >= ? AND detalhe LIKE '%@%'",
				Integer.class, inicio)).isZero();
	}

	@Test
	void quemNaoTemContaSeCadastraPeloConviteJaConfirmado() throws Exception {
		String email = UUID.randomUUID() + "@exemplo.com";
		convidar(email, "CONSULTA").andExpect(status().isCreated());

		mvc.perform(post("/api/auth/register/invitation").with(OrganizacaoWebDados.csrfDaSpa())
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(Map.of("token", convites.tokenPara(email), "fullName", "Bruno Lima",
					"password", OrganizacaoWebDados.SENHA, "cpf", OrganizacaoWebDados.cpf(), "type", "COMUM"))))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.email").value(email));

		UUID bruno = dados.usuario(email);
		assertThat(dados.papel(escritorio, bruno)).isEqualTo("CONSULTA");
		assertThat(dados.pessoal(email)).isNotNull();
		// Sem confirmar o e-mail: o token do convite chegou a ele.
		Cookie sessao = dados.login(email);
		mvc.perform(get("/api/organizations").cookie(sessao)).andExpect(jsonPath("$.length()").value(2));
		assertThat(operacoes()).contains("CADASTRO_POR_CONVITE", "CONVITE_ACEITO");
	}

	@Test
	void cadastroComConviteInvalidoNaoCriaConta() throws Exception {
		String email = UUID.randomUUID() + "@exemplo.com";
		convidar(email, "CONSULTA").andExpect(status().isCreated());
		String token = convites.tokenPara(email);

		for (String invalido : new String[] { token + "x", "sem-ponto", UUID.randomUUID() + token.substring(36) }) {
			mvc.perform(post("/api/auth/register/invitation").with(OrganizacaoWebDados.csrfDaSpa())
				.contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(Map.of("token", invalido, "fullName", "Bruno Lima", "password",
						OrganizacaoWebDados.SENHA, "cpf", OrganizacaoWebDados.cpf(), "type", "COMUM"))))
				.andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.code").value("CONVITE_INVALIDO"));
		}
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM usuario WHERE email = ?", Integer.class, email)).isZero();
	}

	@Test
	void reenviarRevogaOAnteriorERevogadoNaoEntra() throws Exception {
		String ana = dados.cadastrar();
		convidar(ana, "CONSULTA").andExpect(status().isCreated());
		String primeiro = convites.tokenPara(ana);
		UUID id = idDoUnicoPendente();

		mvc.perform(dados.escrita(post(CONVITES + "/" + id + "/resend"), sessaoDoAdmin, escritorio, null))
			.andExpect(status().isCreated());
		String segundo = convites.tokenPara(ana);
		Cookie sessaoDaAna = dados.login(ana);
		aceitar(sessaoDaAna, primeiro).andExpect(status().isUnprocessableContent());

		mvc.perform(dados.escrita(delete(CONVITES + "/" + idDoUnicoPendente()), sessaoDoAdmin, escritorio, null))
			.andExpect(status().isNoContent());
		aceitar(sessaoDaAna, segundo).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.code").value("CONVITE_INVALIDO"));
		assertThat(dados.papel(escritorio, dados.usuario(ana))).isNull();
		assertThat(operacoes()).contains("CONVITE_REVOGADO");
	}

	@Test
	void convidarDeNovoOMesmoEmailDeixaUmSoPendente() throws Exception {
		String ana = dados.cadastrar();
		convidar(ana, "CONSULTA").andExpect(status().isCreated());
		convidar(ana, "REGISTRADOR").andExpect(status().isCreated());

		mvc.perform(get(CONVITES).cookie(sessaoDoAdmin))
			.andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].role").value("REGISTRADOR"));
	}

	@Test
	void muitosConvitesParaOMesmoEmailSaoRecusados() throws Exception {
		String email = UUID.randomUUID() + "@exemplo.com";
		for (int i = 0; i < 3; i++) {
			convidar(email, "CONSULTA").andExpect(status().isCreated());
		}

		convidar(email, "CONSULTA").andExpect(status().isTooManyRequests())
			.andExpect(header().exists("Retry-After"))
			.andExpect(jsonPath("$.code").value("MUITAS_TENTATIVAS"));
		mvc.perform(dados.escrita(post(CONVITES + "/" + idDoUnicoPendente() + "/resend"), sessaoDoAdmin, escritorio, null))
			.andExpect(status().isTooManyRequests());
		assertThat(convites.recebidos().stream().filter(c -> c.recipient().equals(email))).hasSize(3);
	}

	@Test
	void conviteVencidoERecusadoEApareceComoExpirado() throws Exception {
		String ana = dados.cadastrar();
		convidar(ana, "CONSULTA").andExpect(status().isCreated());
		jdbc.update("UPDATE convite_organizacao SET criado_em = now() - interval '8 days', "
				+ "expira_em = now() - interval '1 day' WHERE organizacao_id = ?", escritorio);

		aceitar(dados.login(ana), convites.tokenPara(ana)).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.code").value("CONVITE_INVALIDO"));
		mvc.perform(get(CONVITES).cookie(sessaoDoAdmin)).andExpect(jsonPath("$[0].expired").value(true));
	}

	@Test
	void outraContaNaoAceitaEMembroNaoEConvidado() throws Exception {
		String ana = dados.cadastrar();
		String bruno = dados.cadastrar();
		convidar(ana, "CONSULTA").andExpect(status().isCreated());

		aceitar(dados.login(bruno), convites.tokenPara(ana)).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.code").value("CONVITE_DE_OUTRO_EMAIL"));
		convidar(admin, "CONSULTA").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("JA_E_MEMBRO"));
	}

	@Test
	void organizacaoPessoalNaoConvidaERegistradorNaoGereConvites() throws Exception {
		Cookie naPessoal = dados.loginNa(admin, dados.pessoal(admin));
		mvc.perform(dados.escrita(post(CONVITES), naPessoal, dados.pessoal(admin),
				Map.of("email", "x@exemplo.com", "role", "CONSULTA")))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.code").value("ORGANIZACAO_PESSOAL"));

		String registrador = dados.cadastrar();
		UUID outro = dados.escritorio(Map.of(dados.usuario(dados.cadastrar()), "ADMINISTRADOR",
				dados.usuario(registrador), "REGISTRADOR"));
		Cookie sessao = dados.loginNa(registrador, outro);
		mvc.perform(get(CONVITES).cookie(sessao)).andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("PERMISSAO_NEGADA"));
	}

	@Test
	void conviteDeOutraOrganizacaoNaoEEncontrado() throws Exception {
		String outroAdmin = dados.cadastrar();
		UUID outro = dados.escritorio(Map.of(dados.usuario(outroAdmin), "ADMINISTRADOR"));
		Cookie sessaoDoOutro = dados.loginNa(outroAdmin, outro);
		mvc.perform(dados.escrita(post(CONVITES), sessaoDoOutro, outro,
				Map.of("email", UUID.randomUUID() + "@exemplo.com", "role", "CONSULTA")))
			.andExpect(status().isCreated());
		UUID doOutro = jdbc.queryForObject("SELECT id FROM convite_organizacao WHERE organizacao_id = ?", UUID.class,
				outro);

		for (String id : new String[] { doOutro.toString(), "nao-e-uuid" }) {
			mvc.perform(dados.escrita(delete(CONVITES + "/" + id), sessaoDoAdmin, escritorio, null))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("CONVITE_NAO_ENCONTRADO"));
		}
	}

	private ResultActions convidar(String email, String papel) throws Exception {
		return mvc.perform(dados.escrita(post(CONVITES), sessaoDoAdmin, escritorio,
				Map.of("email", email, "role", papel)));
	}

	private ResultActions aceitar(Cookie sessao, String token) throws Exception {
		return mvc.perform(post(ACEITAR).cookie(sessao).with(OrganizacaoWebDados.csrfDaSpa())
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(Map.of("token", token))));
	}

	private UUID idDoUnicoPendente() {
		return jdbc.queryForObject("SELECT id FROM convite_organizacao WHERE organizacao_id = ? "
				+ "AND aceito_em IS NULL AND revogado_em IS NULL", UUID.class, escritorio);
	}

	private java.util.List<String> operacoes() {
		return jdbc.queryForList("SELECT operacao FROM auditoria WHERE ocorrido_em >= ?", String.class, inicio);
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class Beans {

		@Bean
		OrganizacaoWebDados.Convites convites() {
			return new OrganizacaoWebDados.Convites();
		}

	}

}
