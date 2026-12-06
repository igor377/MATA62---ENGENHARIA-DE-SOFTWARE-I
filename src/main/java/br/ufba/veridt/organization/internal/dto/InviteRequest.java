package br.ufba.veridt.organization.internal.dto;

import br.ufba.veridt.shared.tenancy.Role;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Convite para a organização ativa (ORG-05). */
public record InviteRequest(@NotBlank @Email @Size(max = 254) String email, @NotNull Role role) {

	/** Sem o e-mail: records aparecem em logs e mensagens de erro. */
	@Override
	public String toString() {
		return "InviteRequest[role=" + role + "]";
	}

}
