package br.ufba.veridt.records;

import br.ufba.veridt.shared.error.exception.BusinessException;

/** A chave do arquivo não tem o prefixo da organização dona do registro (ADR-0004, TEN-05). */
public class RecordFileOutsideOrganizationException extends BusinessException {

	public RecordFileOutsideOrganizationException() {
		super("ARQUIVO_FORA_DA_ORGANIZACAO", "O arquivo não pertence à organização do registro.");
	}

}
