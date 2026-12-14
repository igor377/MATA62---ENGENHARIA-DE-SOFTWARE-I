package br.ufba.veridt.credits.internal.gateway;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import br.ufba.veridt.credits.internal.config.PaymentProperties;
import br.ufba.veridt.credits.internal.domain.PaymentMethod;

/**
 * Provedor falso, para desenvolvimento e testes: devolve dados de cobrança fictícios, sem chamada externa, e não conhece
 * pagamento nenhum. O pedido continua pendente até a simulação decidir ou a reconciliação o expirar.
 */
@Component
@ConditionalOnProperty(name = "veridt.payment.provider", havingValue = PaymentProperties.FAKE, matchIfMissing = true)
public class FakePaymentGateway implements PaymentGateway {

	/** PNG transparente de 1x1 pixel: só ocupa o lugar do QR Code. */
	private static final String PLACEHOLDER_QR_CODE = "data:image/png;base64,"
			+ "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=";

	private final PaymentProperties properties;

	public FakePaymentGateway(PaymentProperties properties) {
		this.properties = properties;
	}

	@Override
	public PaymentSession start(PaymentStart request) {
		String externalId = "fake-" + request.purchaseId();
		if (request.method() == PaymentMethod.PIX) {
			String copyPaste = "PIX-FICTICIO-VERIDT-" + request.purchaseId() + "-" + request.amount().toPlainString();
			return new PaymentSession(externalId, null,
					new PaymentSession.PixCharge(PLACEHOLDER_QR_CODE, copyPaste, request.expiresAt()));
		}
		return new PaymentSession(externalId, properties.fakeReturnUrl() + "/" + request.purchaseId(), null);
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
