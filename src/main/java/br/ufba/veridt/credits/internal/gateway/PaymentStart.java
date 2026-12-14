package br.ufba.veridt.credits.internal.gateway;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import br.ufba.veridt.credits.internal.domain.PaymentMethod;

/**
 * O que o provedor precisa para cobrar. O pagador é dado pessoal: fica fora do {@code toString}.
 *
 * @param expiresAt até quando a cobrança vale (o pedido expira junto)
 */
public record PaymentStart(UUID purchaseId, PaymentMethod method, BigDecimal amount, String description,
		Instant expiresAt, Payer payer) {

	@Override
	public String toString() {
		return "PaymentStart[purchaseId=" + purchaseId + ", method=" + method + ", amount=" + amount + "]";
	}

	/** Pagador, dos dados de faturamento do pedido (o Pix exige e-mail e CPF). */
	public record Payer(String fullName, String email, String cpf) {

		@Override
		public String toString() {
			return "Payer[oculto]";
		}

	}

}
