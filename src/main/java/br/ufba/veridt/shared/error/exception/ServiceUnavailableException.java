package br.ufba.veridt.shared.error.exception;

/** O serviço não tem capacidade agora; o cliente pode tentar de novo depois (503). */
public class ServiceUnavailableException extends BusinessException {

	public ServiceUnavailableException(String code, String message) {
		super(code, message);
	}

}
