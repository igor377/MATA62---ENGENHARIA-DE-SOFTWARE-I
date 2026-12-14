package br.ufba.veridt.capture.internal.exception;

import br.ufba.veridt.shared.error.exception.BusinessException;

/** Só http/https em endereços públicos (422). */
public class UrlNotAllowedException extends BusinessException {

	public UrlNotAllowedException() {
		super("URL_NAO_PERMITIDA", "Endereço não permitido para captura.");
	}

}
