package br.ufba.veridt.organization.internal.exception;

import br.ufba.veridt.shared.error.exception.ConflictException;

/** Convite para quem já é membro, ou aceite de quem já entrou. */
public class AlreadyMemberException extends ConflictException {

	public AlreadyMemberException() {
		super("JA_E_MEMBRO", "Este usuário já é membro da organização.");
	}

}
