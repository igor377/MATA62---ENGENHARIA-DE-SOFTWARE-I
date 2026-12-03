package br.ufba.veridt.shared.tenancy;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import java.util.Optional;
import java.util.UUID;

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

	/** Todo usuário é {@code ADMINISTRADOR} de uma organização própria, com todas as permissões. */
	@TestConfiguration(proxyBeanMethods = false)
	public static class TodosAdministradores {

		@Bean
		@Primary
		MembershipProvider todosAdministradores() {
			return userId -> Optional
				.of(new OrganizationContext(UUID.nameUUIDFromBytes(userId.toString().getBytes()), Role.ADMINISTRADOR));
		}

	}

}
