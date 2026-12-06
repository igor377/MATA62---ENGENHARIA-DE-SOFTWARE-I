package br.ufba.veridt.organization.internal.exception;

import br.ufba.veridt.shared.error.exception.BusinessException;

/** Pela rota só se cria escritório: instituição pública existe só na instalação dedicada (TEN-10) e a pessoal nasce no cadastro. */
public class InvalidOrganizationTypeException extends BusinessException {

	public InvalidOrganizationTypeException() {
		super("TIPO_DE_ORGANIZACAO_INVALIDO", "Só é possível criar um escritório.");
	}

}
