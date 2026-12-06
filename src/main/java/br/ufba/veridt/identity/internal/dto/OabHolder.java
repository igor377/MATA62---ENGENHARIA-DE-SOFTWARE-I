package br.ufba.veridt.identity.internal.dto;

import java.util.List;

import br.ufba.veridt.identity.internal.domain.UserType;

/** Pedido de cadastro com tipo e inscrições na OAB, validado por {@code @ValidOab}. */
public interface OabHolder {

	UserType type();

	List<OabRegistrationRequest> oabRegistrations();

}
