package br.ufba.veridt.credits.internal.gateway;

import br.ufba.veridt.shared.error.exception.ServiceUnavailableException;

/** O provedor de pagamento não respondeu, ou respondeu com erro (503). Nada foi cobrado. */
public class PaymentUnavailableException extends ServiceUnavailableException {

	public PaymentUnavailableException() {
		super("PAGAMENTO_INDISPONIVEL", "O provedor de pagamento está indisponível. Tente novamente em instantes.");
	}

}
