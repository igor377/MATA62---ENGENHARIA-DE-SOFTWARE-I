package br.ufba.veridt.organization.internal.exception;

import br.ufba.veridt.shared.error.exception.ResourceNotFoundException;

/** Usuário que não é membro da organização ativa, ou ID inválido: respondem igual. */
public class MemberNotFoundException extends ResourceNotFoundException {

	public MemberNotFoundException() {
		super("MEMBRO_NAO_ENCONTRADO", "Membro não encontrado.");
	}

}
