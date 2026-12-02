package br.ufba.veridt.records.internal.exception;

import br.ufba.veridt.shared.error.exception.BusinessException;

/** Um arquivo do registro sumiu do armazenamento ou não confere com o hash gravado. */
public class IntegrityViolationException extends BusinessException {

	public IntegrityViolationException() {
		super("INTEGRIDADE_VIOLADA", "Um arquivo do registro não confere com o hash registrado.");
	}

}
