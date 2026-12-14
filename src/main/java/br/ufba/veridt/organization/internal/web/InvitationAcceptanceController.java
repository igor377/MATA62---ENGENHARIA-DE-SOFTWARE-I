package br.ufba.veridt.organization.internal.web;

import java.util.UUID;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import br.ufba.veridt.organization.internal.dto.AcceptInvitationRequest;
import br.ufba.veridt.organization.internal.dto.AcceptedInvitationResponse;
import br.ufba.veridt.organization.internal.service.InvitationService;
import br.ufba.veridt.shared.tenancy.PermissionNotRequired;
import jakarta.validation.Valid;

/**
 * Aceite de convite por quem já tem conta (ORG-05). Não depende da organização ativa: o convite é de outra. Quem não
 * tem conta usa {@code POST /api/auth/register/invitation}.
 */
@RestController
@RequestMapping("/api/invitations")
@PermissionNotRequired
public class InvitationAcceptanceController {

	private final InvitationService invitations;

	public InvitationAcceptanceController(InvitationService invitations) {
		this.invitations = invitations;
	}

	@PostMapping("/accept")
	public AcceptedInvitationResponse accept(@Valid @RequestBody AcceptInvitationRequest body,
			Authentication authentication) {
		return new AcceptedInvitationResponse(
				invitations.accept(UUID.fromString(authentication.getName()), body.token()));
	}

}
