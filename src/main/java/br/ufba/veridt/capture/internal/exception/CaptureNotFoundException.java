package br.ufba.veridt.capture.internal.exception;

import br.ufba.veridt.shared.error.exception.ResourceNotFoundException;

/** Captura inexistente, de outra organização ou de outro membro (404). */
public class CaptureNotFoundException extends ResourceNotFoundException {

	public CaptureNotFoundException() {
		super("CAPTURA_NAO_ENCONTRADA", "Captura não encontrada.");
	}

}
