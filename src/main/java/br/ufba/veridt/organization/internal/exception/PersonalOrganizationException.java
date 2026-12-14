package br.ufba.veridt.organization.internal.exception;

import br.ufba.veridt.shared.error.exception.BusinessException;

/** A organização pessoal tem só o dono, como administrador (V9): não recebe convites nem muda membros. */
public class PersonalOrganizationException extends BusinessException {

	public PersonalOrganizationException() {
		super("ORGANIZACAO_PESSOAL", "A organização pessoal não tem outros membros.");
	}

}
