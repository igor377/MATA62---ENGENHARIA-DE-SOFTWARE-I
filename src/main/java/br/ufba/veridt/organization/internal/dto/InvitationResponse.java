package br.ufba.veridt.organization.internal.dto;

import java.time.Instant;
import java.util.UUID;

import br.ufba.veridt.shared.tenancy.Role;

/** Convite pendente, para o administrador. {@code expired} marca o que passou da validade e precisa ser reenviado. */
public record InvitationResponse(UUID id, String email, Role role, Instant createdAt, Instant expiresAt,
		boolean expired) {

	@Override
	public String toString() {
		return "InvitationResponse[id=" + id + "]";
	}

}
