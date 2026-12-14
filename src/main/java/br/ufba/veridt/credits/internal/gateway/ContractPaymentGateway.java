package br.ufba.veridt.credits.internal.gateway;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import br.ufba.veridt.credits.internal.domain.PaymentMethod;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import br.ufba.veridt.credits.internal.config.PaymentProperties;
import br.ufba.veridt.credits.internal.exception.PurchaseUnavailableException;

/**
 * Instalação com créditos por contrato (IMP-02, P19): não há compra online. Os créditos vêm da concessão do
 * administrador; pedir uma compra é recusado antes de gravar qualquer coisa.
 */
@Component
@ConditionalOnProperty(name = "veridt.payment.provider", havingValue = PaymentProperties.CONTRACT)
public class ContractPaymentGateway implements PaymentGateway {

	@Override
	public PaymentSession start(PaymentStart request) {
		throw new PurchaseUnavailableException();
	}

	@Override
	public Optional<ProviderPayment> findPayment(String providerPaymentId) {
		return Optional.empty();
	}

	@Override
	public Optional<ProviderPayment> findByPurchase(UUID purchaseId, PaymentMethod method, Instant createdAt) {
		return Optional.empty();
	}

}
