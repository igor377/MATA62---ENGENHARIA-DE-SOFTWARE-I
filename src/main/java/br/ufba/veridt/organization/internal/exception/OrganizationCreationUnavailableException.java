package br.ufba.veridt.organization.internal.exception;

import br.ufba.veridt.shared.error.exception.BusinessException;

/** Na instalação dedicada a única organização é criada pela configuração inicial (TEN-09). */
public class OrganizationCreationUnavailableException extends BusinessException {

	public OrganizationCreationUnavailableException() {
		super("CRIACAO_DE_ORGANIZACAO_INDISPONIVEL", "Nesta instalação não é possível criar organizações.");
	}

}
