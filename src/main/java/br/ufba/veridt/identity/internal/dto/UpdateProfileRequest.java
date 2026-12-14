package br.ufba.veridt.identity.internal.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Dados do perfil que o próprio usuário pode alterar. E-mail, CPF e tipo ficam como no cadastro. */
public record UpdateProfileRequest(@NotBlank @Size(max = 150) String fullName) {

	/** O nome é dado pessoal: nunca em logs. */
	@Override
	public String toString() {
		return "UpdateProfileRequest[]";
	}

}
