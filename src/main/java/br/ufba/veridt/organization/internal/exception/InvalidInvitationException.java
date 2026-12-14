package br.ufba.veridt.organization.internal.exception;

import br.ufba.veridt.shared.error.exception.BusinessException;

/** Convite inexistente, expirado, revogado ou já usado: todos respondem igual, sem revelar qual é o caso. */
public class InvalidInvitationException extends BusinessException {

	public InvalidInvitationException() {
		super("CONVITE_INVALIDO", "Convite inválido, expirado ou já usado.");
	}

}
