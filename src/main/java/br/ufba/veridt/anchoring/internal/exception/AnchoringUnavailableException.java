package br.ufba.veridt.anchoring.internal.exception;

/**
 * Serviço externo (autoridade de carimbo ou serviço de assinatura) fora do ar, lento ou com resposta inválida. A
 * evidência continua pendente e é tentada de novo (ADR-0005, item 7). A mensagem é um código, sem dado pessoal.
 */
public class AnchoringUnavailableException extends RuntimeException {

	private final String code;

	public AnchoringUnavailableException(String code) {
		super(code);
		this.code = code;
	}

	public AnchoringUnavailableException(String code, Throwable cause) {
		super(code, cause);
		this.code = code;
	}

	public String code() {
		return code;
	}

}
