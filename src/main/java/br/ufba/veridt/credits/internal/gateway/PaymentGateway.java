package br.ufba.veridt.credits.internal.gateway;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import br.ufba.veridt.credits.internal.domain.PaymentMethod;

/**
 * Provedor de pagamento (CRE-04). Inicia a cobrança e responde como está um pagamento; nunca aprova nada por conta
 * própria. Quem decide o pedido é o {@code PaymentConfirmationService}, chamado pelo webhook (CRE-05) e pela
 * reconciliação (CRE-06) com o que o provedor respondeu.
 */
public interface PaymentGateway {

	/**
	 * Chamado fora de transação, depois do commit do pedido.
	 *
	 * @throws PaymentUnavailableException se o provedor não respondeu; o pedido continua pendente e pode ser tentado de
	 * novo com a mesma chave de idempotência
	 */
	PaymentSession start(PaymentStart request);

	/** O pagamento com este ID no provedor (o que o webhook informa). */
	Optional<ProviderPayment> findPayment(String providerPaymentId);

	/** O pagamento mais recente do pedido, se houver (reconciliação). */
	Optional<ProviderPayment> findByPurchase(UUID purchaseId, PaymentMethod method, Instant createdAt);

}
