package br.ufba.veridt.identity.internal.exception;

import br.ufba.veridt.shared.error.exception.BusinessException;

public class OabRegistrationsOnlyForLawyerException extends BusinessException {

	public OabRegistrationsOnlyForLawyerException() {
		super("INSCRICOES_SO_PARA_ADVOGADO", "Só advogado tem inscrições na OAB.");
	}

}
