package br.ufba.veridt.shared.error.exception;

import java.time.Duration;

/** Limite de tentativas atingido (429); {@code retryAfter} vira o cabeçalho {@code Retry-After}. */
public class TooManyRequestsException extends BusinessException {

	private final Duration retryAfter;

	public TooManyRequestsException(Duration retryAfter) {
		super("MUITAS_TENTATIVAS", "Muitas tentativas. Aguarde alguns minutos e tente de novo.");
		this.retryAfter = retryAfter;
	}

	public Duration getRetryAfter() {
		return retryAfter;
	}

}
