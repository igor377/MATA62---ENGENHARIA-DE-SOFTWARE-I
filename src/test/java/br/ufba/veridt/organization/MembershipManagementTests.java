package br.ufba.veridt.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import br.ufba.veridt.TestcontainersConfiguration;
import br.ufba.veridt.notification.internal.sender.EmailSender;
import jakarta.servlet.http.Cookie;
import tools.jackson.databind.json.JsonMapper;

/** Membros da organização ativa (ORG-05, ORG-06): listar, trocar papel, remover e o último administrador. */
@SpringBootTest
@AutoConfigureMockMvc
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import(TestcontainersConfiguration.class)
class MembershipManagementTests {

	private static final String MEMBROS = "/api/organizations/active/members";

	@MockitoBean
	private EmailSender emailSender;

	private final MockMvc mvc;
	private final JdbcTemplate jdbc;
	private final OrganizacaoWebDados dados;

	private OffsetDateTime inicio;
	private String admin;
	private String bruno;
	private UUID escritorio;
	private Cookie sessaoDoAdmin;

	MembershipManagementTests(MockMvc mvc, JsonMapper json,
			@Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate jdbc) {
		this.mvc = mvc;
		this.jdbc = jdbc;
		this.dados = new OrganizacaoWebDados(mvc, json, jdbc);
	}

	@BeforeEach
	void preparar() throws Exception {
		inicio = OffsetDateTime.now(ZoneOffset.UTC);
		admin = dados.cadastrar();
		bruno = dados.cadastrar();
		escritorio = dados.escritorio(
				Map.of(dados.usuario(admin), "ADMINISTRADOR", dados.usuario(bruno), "REGISTRADOR"));
		sessaoDoAdmin = dados.loginNa(admin, escritorio);
	}

	@Test
	void administradorListaOsMembrosComNomeEmailEPapel() throws Exception {
		mvc.perform(get(MEMBROS).cookie(sessaoDoAdmin))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(2))
			.andExpect(jsonPath("$[?(@.email == '" + bruno + "')].role").value("REGISTRADOR"))
			.andExpect(jsonPath("$[?(@.email == '" + admin + "')].fullName").value("Ana Souza"));
	}

	@Test
	void trocarPapelEncerraAsSessoesDoMembro() throws Exception {
		Cookie sessaoDoBruno = dados.loginNa(bruno, escritorio);
		mvc.perform(get("/api/records").cookie(sessaoDoBruno)).andExpect(status().isOk());

		trocarPapel(bruno, "CONSULTA").andExpect(status().isOk()).andExpect(jsonPath("$.role").value("CONSULTA"));

		mvc.perform(get("/api/records").cookie(sessaoDoBruno)).andExpect(status().isUnauthorized());
		mvc.perform(get(MEMBROS).cookie(sessaoDoAdmin)).andExpect(status().isOk());
		Cookie nova = dados.login(bruno);
		mvc.perform(get("/api/organizations").cookie(nova))
			.andExpect(jsonPath("$[?(@.id == '" + escritorio + "')].role").value("CONSULTA"));
		assertThat(operacoes()).contains("PAPEL_ALTERADO");
	}

	@Test
	void removerTiraOMembroEEncerraAsSessoesDele() throws Exception {
		Cookie sessaoDoBruno = dados.loginNa(bruno, escritorio);

		mvc.perform(dados.escrita(delete(MEMBROS + "/" + dados.usuario(bruno)), sessaoDoAdmin, escritorio, null))
			.andExpect(status().isNoContent());

		assertThat(dados.papel(escritorio, dados.usuario(bruno))).isNull();
		mvc.perform(get("/api/records").cookie(sessaoDoBruno)).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/organizations").cookie(dados.login(bruno))).andExpect(jsonPath("$.length()").value(1));
		assertThat(operacoes()).contains("MEMBRO_REMOVIDO");
	}

	@Test
	void ultimoAdministradorNaoPodeSerRebaixadoNemRemovido() throws Exception {
		trocarPapel(admin, "CONSULTA").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("ULTIMO_ADMINISTRADOR"));
		mvc.perform(dados.escrita(delete(MEMBROS + "/" + dados.usuario(admin)), sessaoDoAdmin, escritorio, null))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("ULTIMO_ADMINISTRADOR"));

		trocarPapel(bruno, "ADMINISTRADOR").andExpect(status().isOk());
		trocarPapel(admin, "CONSULTA").andExpect(status().isOk());
		assertThat(dados.papel(escritorio, dados.usuario(admin))).isEqualTo("CONSULTA");
	}

	@Test
	void doisAdministradoresQueSeRemovemAoMesmoTempoDeixamUm() throws Exception {
		trocarPapel(bruno, "ADMINISTRADOR").andExpect(status().isOk());
		Cookie sessaoDoBruno = dados.loginNa(bruno, escritorio);
		CyclicBarrier largada = new CyclicBarrier(2);
		ExecutorService threads = Executors.newFixedThreadPool(2);
		try {
			List<Future<Integer>> resultados = new ArrayList<>();
			resultados.add(threads.submit(() -> remover(largada, sessaoDoAdmin, bruno)));
			resultados.add(threads.submit(() -> remover(largada, sessaoDoBruno, admin)));
			List<Integer> status = new ArrayList<>();
			for (Future<Integer> resultado : resultados) {
				status.add(resultado.get(30, TimeUnit.SECONDS));
			}
			// A segunda espera a trava da primeira e recebe 409, ou já chega com a sessão encerrada (401).
			assertThat(status).containsOnlyOnce(204);
		}
		finally {
			threads.shutdownNow();
		}
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM membro_organizacao WHERE organizacao_id = ? "
				+ "AND papel = 'ADMINISTRADOR'", Integer.class, escritorio)).isEqualTo(1);
	}

	@Test
	void membroDeOutraOrganizacaoOuIdInvalidoNaoEEncontrado() throws Exception {
		String estranho = dados.cadastrar();
		for (String id : new String[] { dados.usuario(estranho).toString(), "nao-e-uuid" }) {
			mvc.perform(dados.escrita(put(MEMBROS + "/" + id + "/role"), sessaoDoAdmin, escritorio,
					Map.of("role", "CONSULTA")))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("MEMBRO_NAO_ENCONTRADO"));
		}
	}

	@Test
	void organizacaoPessoalNaoMudaMembrosERegistradorNaoGere() throws Exception {
		Cookie naPessoal = dados.loginNa(admin, dados.pessoal(admin));
		mvc.perform(dados.escrita(put(MEMBROS + "/" + dados.usuario(admin) + "/role"), naPessoal,
				dados.pessoal(admin), Map.of("role", "CONSULTA")))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.code").value("ORGANIZACAO_PESSOAL"));

		Cookie sessaoDoBruno = dados.loginNa(bruno, escritorio);
		mvc.perform(get(MEMBROS).cookie(sessaoDoBruno)).andExpect(status().isForbidden());
	}

	private ResultActions trocarPapel(String email, String papel) throws Exception {
		return mvc.perform(dados.escrita(put(MEMBROS + "/" + dados.usuario(email) + "/role"), sessaoDoAdmin,
				escritorio, Map.of("role", papel)));
	}

	private int remover(CyclicBarrier largada, Cookie sessao, String alvo) throws Exception {
		var request = dados.escrita(delete(MEMBROS + "/" + dados.usuario(alvo)), sessao, escritorio, null);
		largada.await(10, TimeUnit.SECONDS);
		return mvc.perform(request).andReturn().getResponse().getStatus();
	}

	private List<String> operacoes() {
		return jdbc.queryForList("SELECT operacao FROM auditoria WHERE ocorrido_em >= ?", String.class, inicio);
	}

}
