package br.ufba.veridt.organization.internal.exception;

import br.ufba.veridt.shared.error.exception.ResourceNotFoundException;

/** Organização inexistente ou da qual o usuário não é membro: as duas respondem igual, sem revelar qual é o caso. */
public class OrganizationNotFoundException extends ResourceNotFoundException {

	public OrganizationNotFoundException() {
		super("ORGANIZACAO_NAO_ENCONTRADA", "Organização não encontrada.");
	}

}
