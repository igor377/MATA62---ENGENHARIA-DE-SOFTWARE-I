package br.ufba.veridt.organization.internal.web;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import br.ufba.veridt.organization.internal.dto.CreateOrganizationRequest;
import br.ufba.veridt.organization.internal.dto.OrganizationSummaryResponse;
import br.ufba.veridt.organization.internal.dto.SelectOrganizationRequest;
import br.ufba.veridt.organization.internal.service.MembershipService;
import br.ufba.veridt.organization.internal.service.OrganizationCreationService;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.PermissionNotRequired;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

/**
 * Organizações do usuário logado e troca rápida da ativa, sem sair do sistema. Não exige papel: cada usuário só vê e
 * escolhe as organizações das quais é membro.
 */
@RestController
@RequestMapping("/api/organizations")
@PermissionNotRequired
public class OrganizationController {

	private final MembershipService memberships;
	private final OrganizationCreationService creation;

	public OrganizationController(MembershipService memberships, OrganizationCreationService creation) {
		this.memberships = memberships;
		this.creation = creation;
	}

	/** Cria um escritório com o usuário como administrador (ORG-08). Não exige papel: vale para qualquer conta. */
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public OrganizationSummaryResponse create(@Valid @RequestBody CreateOrganizationRequest body,
			Authentication authentication) {
		return creation.create(userId(authentication), body.name(), body.type());
	}

	@GetMapping
	public List<OrganizationSummaryResponse> list(Authentication authentication) {
		return memberships.list(userId(authentication), activeOrganizationId());
	}

	@PutMapping("/active")
	public OrganizationSummaryResponse select(@Valid @RequestBody SelectOrganizationRequest body,
			Authentication authentication, HttpServletRequest request) {
		UUID userId = userId(authentication);
		OrganizationContext selected = memberships.select(userId, body.organizationId());
		request.getSession().setAttribute(OrganizationContext.SESSION_ATTRIBUTE, selected);
		OrganizationContext.set(selected);
		return memberships.list(userId, selected.organizationId()).stream()
			.filter(OrganizationSummaryResponse::active)
			.findFirst()
			.orElseThrow();
	}

	private static UUID activeOrganizationId() {
		OrganizationContext active = OrganizationContext.current();
		return active == null ? null : active.organizationId();
	}

	private static UUID userId(Authentication authentication) {
		return UUID.fromString(authentication.getName());
	}

}
