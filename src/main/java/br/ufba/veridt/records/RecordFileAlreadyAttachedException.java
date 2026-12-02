package br.ufba.veridt.records;

import br.ufba.veridt.shared.error.exception.ConflictException;

public class RecordFileAlreadyAttachedException extends ConflictException {

	public RecordFileAlreadyAttachedException() {
		super("ARQUIVO_JA_ANEXADO", "O arquivo já está anexado a um registro.");
	}

}
