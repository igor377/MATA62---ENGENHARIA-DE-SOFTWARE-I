package br.ufba.veridt.credits.internal.gateway;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Pagamento como o provedor o descreve, consultado direto nele: o webhook nunca confia no corpo da notificação.
 *
 * @param id ID do pagamento no provedor
 * @param purchaseId pedido informado como referência externa na cobrança; nulo se o pagamento não veio do Veridt
 * @param amount valor pago, conferido com o total do pedido antes de conceder créditos
 */
public record ProviderPayment(String id, UUID purchaseId, ProviderPaymentState state, BigDecimal amount) {
}
