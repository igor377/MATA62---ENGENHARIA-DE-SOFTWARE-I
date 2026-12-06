package br.ufba.veridt.organization;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.event.TransactionalEventListener;

import br.ufba.veridt.notification.EmailRequested;
import br.ufba.veridt.notification.EmailType;
import jakarta.servlet.http.Cookie;
import tools.jackson.databind.json.JsonMapper;

/**
 * Cadastro, login real (cookie {@code SESSION}) e escritórios para os testes de rota de organização. O {@code jdbc} é o
 * do dono, que grava sem passar pelo RLS.
 */
class OrganizacaoWebDados {

	static final String SENHA = "Senha#Forte1";
	/** Cabeçalho da ORG-09: a organização que a tela está mostrando. */
	static final String ORGANIZACAO_DA_TELA = "X-Organizacao-Id";

	private final MockMvc mvc;
	private final JsonMapper json;
	private final JdbcTemplate jdbc;

	OrganizacaoWebDados(MockMvc mvc, JsonMapper json, JdbcTemplate jdbc) {
		this.mvc = mvc;
		this.json = json;
		this.jdbc = jdbc;
	}

	/** Conta confirmada, com e-mail aleatório; devolve o e-mail. */
	String cadastrar() throws Exception {
		String email = UUID.randomUUID() + "@exemplo.com";
		mvc.perform(post("/api/auth/register").with(csrfDaSpa())
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(Map.of("fullName", "Ana Souza", "email", email, "password", SENHA, "cpf",
					cpf(), "type", "COMUM"))))
			.andExpect(status().isCreated());
		jdbc.update("UPDATE usuario SET email_confirmado_em = now() WHERE email = ?", email);
		return email;
	}

	Cookie login(String email) throws Exception {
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

	/** Login e troca para a organização pedida. */
	Cookie loginNa(String email, UUID organizacao) throws Exception {
		Cookie sessao = login(email);
		mvc.perform(put("/api/organizations/active").cookie(sessao).with(csrfDaSpa())
			.contentType(MediaType.APPLICATION_JSON)
			.content(json.writeValueAsString(Map.of("organizationId", organizacao.toString()))))
			.andExpect(status().isOk());
		return sessao;
	}

	UUID usuario(String email) {
		return jdbc.queryForObject("SELECT id FROM usuario WHERE email = ?", UUID.class, email);
	}

	UUID pessoal(String email) {
		return jdbc.queryForObject("SELECT id FROM organizacao WHERE usuario_pessoal_id = ?", UUID.class,
				usuario(email));
	}

	/** Escritório com os membros pedidos, gravado numa transação só (a verificação da V9 roda no commit). */
	UUID escritorio(Map<UUID, String> membros) {
		UUID id = UUID.randomUUID();
		jdbc.execute((java.sql.Connection conexao) -> {
			conexao.setAutoCommit(false);
			try (var org = conexao.prepareStatement(
					"INSERT INTO organizacao (id, tipo, nome, criado_em) VALUES (?, 'ESCRITORIO', 'Silva & Souza', now())");
					var membro = conexao.prepareStatement("INSERT INTO membro_organizacao "
							+ "(id, organizacao_id, usuario_id, papel, entrou_em) VALUES (?, ?, ?, ?, now())")) {
				org.setObject(1, id);
				org.executeUpdate();
				for (Map.Entry<UUID, String> linha : membros.entrySet()) {
					membro.setObject(1, UUID.randomUUID());
					membro.setObject(2, id);
					membro.setObject(3, linha.getKey());
					membro.setString(4, linha.getValue());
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

	String papel(UUID organizacao, UUID usuario) {
		List<String> papeis = jdbc.queryForList(
				"SELECT papel FROM membro_organizacao WHERE organizacao_id = ? AND usuario_id = ?", String.class,
				organizacao, usuario);
		return papeis.isEmpty() ? null : papeis.getFirst();
	}

	/** Escrita com sessão, CSRF e a organização da tela (ORG-09). */
	MockHttpServletRequestBuilder escrita(MockHttpServletRequestBuilder request, Cookie sessao, UUID organizacao,
			Object corpo) throws Exception {
		request.cookie(sessao).with(csrfDaSpa()).header(ORGANIZACAO_DA_TELA, organizacao.toString());
		if (corpo != null) {
			request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(corpo));
		}
		return request;
	}

	/** Token no cookie e no cabeçalho, como a SPA (o {@code csrf()} do Spring contamina outros testes). */
	static RequestPostProcessor csrfDaSpa() {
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

	static String cpf() {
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

	/** Guarda os e-mails de convite pedidos (depois do commit, como o envio real). */
	static class Convites {

		private final List<EmailRequested> recebidos = new CopyOnWriteArrayList<>();

		@TransactionalEventListener
		void on(EmailRequested event) {
			if (event.type() == EmailType.CONVITE_ORGANIZACAO) {
				recebidos.add(event);
			}
		}

		/** Token do último convite enviado para o e-mail. */
		String tokenPara(String email) {
			String link = recebidos.reversed().stream()
				.filter(evento -> evento.recipient().equalsIgnoreCase(email))
				.findFirst()
				.orElseThrow(() -> new AssertionError("Nenhum convite para o e-mail"))
				.parameters()
				.get("link");
			return link.substring(link.indexOf("token=") + "token=".length());
		}

		List<EmailRequested> recebidos() {
			return List.copyOf(recebidos);
		}

	}

}
