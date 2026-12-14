package br.ufba.veridt.identity.internal.exception;

import br.ufba.veridt.shared.error.exception.BusinessException;

/** 422, e não 401: a sessão continua válida, e a SPA não deve tratar o erro como fim da sessão. */
public class WrongCurrentPasswordException extends BusinessException {

	public WrongCurrentPasswordException() {
		super("SENHA_ATUAL_INCORRETA", "A senha atual está incorreta.");
	}

}
