package br.ufba.veridt.identity.internal.config;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import br.ufba.veridt.identity.MembershipProvider;
import br.ufba.veridt.identity.internal.service.ResponsiblePersons;
import br.ufba.veridt.shared.session.ResponsiblePerson;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * Põe a organização ativa da sessão no {@link OrganizationContext} durante a requisição. Se a sessão autenticada ainda
 * não tem uma (aberta antes desta versão), escolhe a padrão pelo {@link MembershipProvider} e a guarda. Do mesmo modo
 * refaz a cópia do responsável ({@link ResponsiblePerson}, P5) que falte numa sessão aberta antes da V18.
 */
class ActiveOrganizationFilter extends OncePerRequestFilter {

	private final ObjectProvider<MembershipProvider> memberships;
	private final ResponsiblePersons responsiblePersons;

	ActiveOrganizationFilter(ObjectProvider<MembershipProvider> memberships, ResponsiblePersons responsiblePersons) {
		this.memberships = memberships;
		this.responsiblePersons = responsiblePersons;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		OrganizationContext.set(resolve(request));
		try {
			chain.doFilter(request, response);
		}
		finally {
			OrganizationContext.clear();
		}
	}

	private OrganizationContext resolve(HttpServletRequest request) {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication == null || !authentication.isAuthenticated()
				|| authentication instanceof AnonymousAuthenticationToken) {
			return null;
		}
		HttpSession session = request.getSession(false);
		if (session != null && session.getAttribute(ResponsiblePerson.SESSION_ATTRIBUTE) == null) {
			userId(authentication).flatMap(responsiblePersons::forUser)
				.ifPresent(person -> session.setAttribute(ResponsiblePerson.SESSION_ATTRIBUTE, person));
		}
		if (session != null && session.getAttribute(OrganizationContext.SESSION_ATTRIBUTE) instanceof OrganizationContext
				stored) {
			return stored;
		}
		OrganizationContext initial = initialFor(authentication);
		if (initial != null) {
			request.getSession().setAttribute(OrganizationContext.SESSION_ATTRIBUTE, initial);
		}
		return initial;
	}

	private OrganizationContext initialFor(Authentication authentication) {
		MembershipProvider provider = memberships.getIfAvailable();
		if (provider == null) {
			return null;
		}
		return userId(authentication).flatMap(provider::defaultOrganization).orElse(null);
	}

	/** O nome do principal é o UUID do usuário; outro formato (usuário de teste) não tem conta. */
	private static Optional<UUID> userId(Authentication authentication) {
		try {
			return Optional.of(UUID.fromString(authentication.getName()));
		}
		catch (IllegalArgumentException ex) {
			return Optional.empty();
		}
	}

}
