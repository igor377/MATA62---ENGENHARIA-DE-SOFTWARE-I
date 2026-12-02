package br.ufba.veridt.records;

import br.ufba.veridt.shared.error.exception.ResourceNotFoundException;

/** Registro inexistente ou de outro usuário: a resposta é a mesma, para não revelar registros alheios. */
public class RecordNotFoundException extends ResourceNotFoundException {

	public RecordNotFoundException() {
		super("REGISTRO_NAO_ENCONTRADO", "Registro não encontrado.");
	}

}
