package br.ufba.veridt.records;

import br.ufba.veridt.shared.error.exception.BusinessException;

/** O arquivo informado não existe no storage ou não tem o tamanho e o hash informados. */
public class RecordFileMismatchException extends BusinessException {

	public RecordFileMismatchException() {
		super("ARQUIVO_DIVERGENTE", "O arquivo não confere com o armazenamento.");
	}

}
