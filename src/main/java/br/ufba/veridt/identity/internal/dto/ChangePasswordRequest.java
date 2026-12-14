package br.ufba.veridt.identity.internal.dto;

import br.ufba.veridt.identity.internal.validation.StrongPassword;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** Troca de senha com a sessão aberta: a senha atual é exigida, para uma sessão esquecida aberta não bastar. */
public record ChangePasswordRequest(@NotBlank String currentPassword, @NotNull @StrongPassword String newPassword) {

	/** As senhas nunca podem aparecer em logs. */
	@Override
	public String toString() {
		return "ChangePasswordRequest[]";
	}

}
