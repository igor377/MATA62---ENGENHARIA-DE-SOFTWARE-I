package br.ufba.veridt.organization.internal.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Aceite de um convite por quem já tem conta. */
public record AcceptInvitationRequest(@NotBlank @Size(max = 200) String token) {

	@Override
	public String toString() {
		return "AcceptInvitationRequest[]";
	}

}
