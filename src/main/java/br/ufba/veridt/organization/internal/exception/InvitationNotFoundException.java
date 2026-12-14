package br.ufba.veridt.organization.internal.exception;

import br.ufba.veridt.shared.error.exception.ResourceNotFoundException;

/** Convite inexistente, de outra organização ou que não está mais pendente. */
public class InvitationNotFoundException extends ResourceNotFoundException {

	public InvitationNotFoundException() {
		super("CONVITE_NAO_ENCONTRADO", "Convite não encontrado.");
	}

}
