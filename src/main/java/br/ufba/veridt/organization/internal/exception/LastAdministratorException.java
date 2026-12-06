package br.ufba.veridt.organization.internal.exception;

import br.ufba.veridt.shared.error.exception.ConflictException;

/** Rebaixar ou remover o último administrador deixaria a organização sem ninguém para geri-la. */
public class LastAdministratorException extends ConflictException {

	public LastAdministratorException() {
		super("ULTIMO_ADMINISTRADOR", "A organização precisa de ao menos um administrador.");
	}

}
