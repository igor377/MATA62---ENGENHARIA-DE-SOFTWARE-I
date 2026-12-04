package br.ufba.veridt.records;

import br.ufba.veridt.shared.error.exception.ConflictException;

public class RecordClosedException extends ConflictException {

	public RecordClosedException() {
		super("REGISTRO_ENCERRADO", "O registro já foi concluído ou interrompido.");
	}

}
