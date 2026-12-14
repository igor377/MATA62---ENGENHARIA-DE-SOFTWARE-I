package br.ufba.veridt.identity.internal.dto;

import java.util.List;

import br.ufba.veridt.identity.internal.domain.UserType;
import br.ufba.veridt.identity.internal.validation.ValidOab;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Nova lista de inscrições na OAB do advogado, que substitui a atual. Valem as regras do cadastro ({@code @ValidOab}):
 * ao menos uma, no máximo uma principal e nenhuma repetida.
 */
@ValidOab
public record UpdateOabRegistrationsRequest(
		@NotNull @Size(max = 30) List<@NotNull @Valid OabRegistrationRequest> oabRegistrations) implements OabHolder {

	/** Só advogado edita as inscrições; o tipo não muda por aqui. */
	@Override
	public UserType type() {
		return UserType.ADVOGADO;
	}

}
