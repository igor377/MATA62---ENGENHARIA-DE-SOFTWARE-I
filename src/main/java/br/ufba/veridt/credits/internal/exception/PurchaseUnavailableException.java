package br.ufba.veridt.credits.internal.exception;

import br.ufba.veridt.shared.error.exception.BusinessException;

/** Instalação com créditos por contrato (IMP-02): não há compra online. */
public class PurchaseUnavailableException extends BusinessException {

	public PurchaseUnavailableException() {
		super("COMPRA_INDISPONIVEL", "Esta instalação não vende créditos: eles são concedidos pelo administrador.");
	}

}
