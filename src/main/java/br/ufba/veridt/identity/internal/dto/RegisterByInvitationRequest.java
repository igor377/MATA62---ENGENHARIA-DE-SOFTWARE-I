package br.ufba.veridt.identity.internal.dto;

import java.util.List;

import br.ufba.veridt.identity.internal.domain.UserType;
import br.ufba.veridt.identity.internal.validation.StrongPassword;
import br.ufba.veridt.identity.internal.validation.ValidOab;
import br.ufba.veridt.shared.validation.Cpf;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Cadastro pelo link de um convite (ORG-05, P21). Sem e-mail: a conta nasce com o e-mail do convite, já confirmado,
 * porque o token chegou a esse endereço.
 */
@ValidOab
public record RegisterByInvitationRequest(
		@NotBlank @Size(max = 200) String token,
		@NotBlank @Size(max = 150) String fullName,
		@NotNull @StrongPassword String password,
		@NotBlank @Cpf String cpf,
		@NotNull UserType type,
		@Size(max = 30) List<@NotNull @Valid OabRegistrationRequest> oabRegistrations) implements OabHolder {

	/** Esconde token, senha e CPF em logs e mensagens de erro. */
	@Override
	public String toString() {
		return "RegisterByInvitationRequest[type=" + type + "]";
	}

	public RegisterUserRequest withEmail(String email) {
		return new RegisterUserRequest(fullName, email, password, cpf, type, oabRegistrations);
	}

}
