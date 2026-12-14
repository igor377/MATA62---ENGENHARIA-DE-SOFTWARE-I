package br.ufba.veridt.organization.internal.dto;

import java.time.Instant;
import java.util.UUID;

import br.ufba.veridt.shared.tenancy.Role;

/** Membro da organização ativa, para o administrador. */
public record MemberResponse(UUID userId, String fullName, String email, Role role, Instant joinedAt) {

	@Override
	public String toString() {
		return "MemberResponse[userId=" + userId + ", role=" + role + "]";
	}

}
