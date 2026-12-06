package br.ufba.veridt.capture.internal.exception;

import br.ufba.veridt.shared.error.exception.ServiceUnavailableException;

/** Sem vaga para outra captura simultânea; nada foi cobrado (503). */
public class CaptureCapacityException extends ServiceUnavailableException {

	public CaptureCapacityException() {
		super("CAPACIDADE_DE_CAPTURA_ESGOTADA", "Todas as capturas simultâneas estão em uso. Tente de novo em instantes.");
	}

}
