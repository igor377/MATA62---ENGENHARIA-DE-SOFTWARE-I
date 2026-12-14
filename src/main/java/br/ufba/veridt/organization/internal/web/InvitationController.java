package br.ufba.veridt.organization.internal.web;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import br.ufba.veridt.organization.internal.dto.InvitationResponse;
import br.ufba.veridt.organization.internal.dto.InviteRequest;
import br.ufba.veridt.organization.internal.service.InvitationService;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Permission;
import br.ufba.veridt.shared.tenancy.RequiresPermission;
import jakarta.validation.Valid;

/** Convites da organização ativa (ORG-05, ORG-07). Só o administrador. */
@RestController
@RequestMapping("/api/organizations/active/invitations")
@RequiresPermission(Permission.GERIR_ORGANIZACAO)
public class InvitationController {

	private final InvitationService invitations;

	public InvitationController(InvitationService invitations) {
		this.invitations = invitations;
	}

	@GetMapping
	public List<InvitationResponse> listPending() {
		return invitations.listPending(OrganizationContext.require().organizationId());
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public InvitationResponse invite(@Valid @RequestBody InviteRequest body, Authentication authentication) {
		return invitations.invite(OrganizationContext.require().organizationId(), actor(authentication), body.email(),
				body.role());
	}

	@PostMapping("/{id}/resend")
	@ResponseStatus(HttpStatus.CREATED)
	public InvitationResponse resend(@PathVariable String id, Authentication authentication) {
		return invitations.resend(OrganizationContext.require().organizationId(), actor(authentication), id);
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void revoke(@PathVariable String id, Authentication authentication) {
		invitations.revoke(OrganizationContext.require().organizationId(), actor(authentication), id);
	}

	private static UUID actor(Authentication authentication) {
		return UUID.fromString(authentication.getName());
	}

}
