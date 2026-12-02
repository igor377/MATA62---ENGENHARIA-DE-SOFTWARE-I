package br.ufba.veridt.records.internal.exception;

import br.ufba.veridt.shared.error.exception.ConflictException;

public class RecordInProgressException extends ConflictException {

	public RecordInProgressException() {
		super("REGISTRO_EM_ANDAMENTO", "O registro ainda está em andamento.");
	}

}
