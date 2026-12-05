package br.ufba.veridt.organization.internal.exception;

import br.ufba.veridt.shared.error.exception.BusinessException;

/** O convite só pode ser aceito pela conta com o e-mail convidado (P20). */
public class InvitationForAnotherEmailException extends BusinessException {

	public InvitationForAnotherEmailException() {
		super("CONVITE_DE_OUTRO_EMAIL", "Este convite foi enviado para outro e-mail.");
	}

}
