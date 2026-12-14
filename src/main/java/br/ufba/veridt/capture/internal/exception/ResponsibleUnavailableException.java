package br.ufba.veridt.capture.internal.exception;

import br.ufba.veridt.shared.error.exception.BusinessException;

/** A sessão não tem a cópia do responsável (P5) e ela não pôde ser refeita (422). */
public class ResponsibleUnavailableException extends BusinessException {

	public ResponsibleUnavailableException() {
		super("RESPONSAVEL_INDISPONIVEL", "Não foi possível identificar o responsável. Entre de novo.");
	}

}
