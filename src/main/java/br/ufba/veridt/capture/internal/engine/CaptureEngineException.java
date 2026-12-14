package br.ufba.veridt.capture.internal.engine;

/** Falha do navegador ou do codificador. A mensagem é técnica e não vai para a resposta da API. */
public class CaptureEngineException extends RuntimeException {

	public CaptureEngineException(String message, Throwable cause) {
		super(message, cause);
	}

	public CaptureEngineException(String message) {
		super(message);
	}

}
