package br.ufba.veridt.identity.internal.config;

import java.io.IOException;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import br.ufba.veridt.identity.MembershipProvider;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * Põe a organização ativa da sessão no {@link OrganizationContext} durante a requisição. Se a sessão autenticada ainda
 * não tem uma (aberta antes desta versão), escolhe a padrão pelo {@link MembershipProvider} e a guarda.
 */
class ActiveOrganizationFilter extends OncePerRequestFilter {

	private final ObjectProvider<MembershipProvider> memberships;

	ActiveOrganizationFilter(ObjectProvider<MembershipProvider> memberships) {
		this.memberships = memberships;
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
		UUID userId;
		try {
			userId = UUID.fromString(authentication.getName());
		}
		catch (IllegalArgumentException ex) {
			return null;
		}
		return provider.defaultOrganization(userId).orElse(null);
	}

}
