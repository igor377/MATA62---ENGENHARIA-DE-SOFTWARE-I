package br.ufba.veridt.shared.tenancy;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import br.ufba.veridt.identity.MembershipProvider;

/**
 * Apoio aos testes de rotas que exigem organização ativa (ADR-0003). O Spring Session substitui a sessão do MockMvc,
 * então a organização não pode ser posta na sessão pelo teste: o filtro a obtém do {@link MembershipProvider}, como faz
 * com uma sessão aberta antes do login guardar a organização.
 */
public final class TenancyTestData {

	private TenancyTestData() {
	}

	/** Usuário autenticado; a organização ativa vem do provider de {@link TodosAdministradores}. */
	public static RequestPostProcessor logado(UUID userId) {
		return user(userId.toString());
	}

	/**
	 * Todo usuário é {@code ADMINISTRADOR} de uma organização própria, com todas as permissões, salvo o que o teste
	 * definir em {@link OrganizacoesDeTeste} (injetável).
	 */
	@TestConfiguration(proxyBeanMethods = false)
	public static class TodosAdministradores {

		@Bean
		@Primary
		OrganizacoesDeTeste todosAdministradores() {
			return new OrganizacoesDeTeste();
		}

	}

	/** Organização ativa de cada usuário nos testes de rota. Cada requisição sem cookie abre uma sessão nova e relê. */
	public static class OrganizacoesDeTeste implements MembershipProvider {

		private final Map<UUID, OrganizationContext> definidas = new ConcurrentHashMap<>();

		/** Põe o usuário na organização, com o papel dado (por exemplo, dois membros da mesma organização). */
		public void definir(UUID userId, UUID organizationId, Role role) {
			definidas.put(userId, new OrganizationContext(organizationId, role));
		}

		/** Organização própria que o usuário recebe quando o teste não define outra. */
		public static UUID propria(UUID userId) {
			return UUID.nameUUIDFromBytes(userId.toString().getBytes());
		}

		/** Cabeçalho da ORG-09 com a organização ativa do usuário, como a tela enviaria numa escrita. */
		public RequestPostProcessor naTela(UUID userId) {
			return request -> {
				request.addHeader(PermissionInterceptor.ORGANIZATION_HEADER,
						defaultOrganization(userId).orElseThrow().organizationId().toString());
				return request;
			};
		}

		@Override
		public Optional<OrganizationContext> defaultOrganization(UUID userId) {
			return Optional.of(definidas.getOrDefault(userId, new OrganizationContext(propria(userId), Role.ADMINISTRADOR)));
		}

	}

}
