package br.ufba.veridt.identity.internal.exception;

import br.ufba.veridt.shared.error.exception.BusinessException;

/** Na instalação dedicada não há cadastro aberto: a conta nasce de um convite da organização (P21, ORG-05). */
public class RegistrationByInvitationOnlyException extends BusinessException {

	public RegistrationByInvitationOnlyException() {
		super("CADASTRO_SOMENTE_POR_CONVITE", "Nesta instalação o cadastro é feito só por convite da organização.");
	}

}
