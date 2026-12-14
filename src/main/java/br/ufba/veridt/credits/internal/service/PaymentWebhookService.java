package br.ufba.veridt.credits.internal.service;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import br.ufba.veridt.credits.internal.audit.CreditsAuditOperation;
import br.ufba.veridt.credits.internal.config.PaymentProperties;
import br.ufba.veridt.credits.internal.gateway.PaymentGateway;
import br.ufba.veridt.credits.internal.gateway.ProviderPayment;
import br.ufba.veridt.credits.internal.gateway.WebhookSignature;
import br.ufba.veridt.credits.internal.repository.PaymentRoutingRepository;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.shared.audit.AuditStream;
import br.ufba.veridt.shared.error.exception.UnauthorizedException;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Role;

/**
 * Notificação de pagamento do Mercado Pago (CRE-05). Confere a assinatura e não confia em mais nada do corpo: consulta o
 * pagamento no provedor, acha a organização do pedido pela tabela de roteamento e confirma dentro dela (o webhook chega
 * sem organização e o RLS esconderia o pedido). Repetida, não tem efeito; sem pedido conhecido, é auditada e aceita,
 * para o provedor parar de reenviar.
 */
@Service
@ConditionalOnProperty(name = "veridt.payment.provider", havingValue = PaymentProperties.MERCADO_PAGO)
public class PaymentWebhookService {

	private final PaymentGateway gateway;
	private final PaymentRoutingRepository routing;
	private final PaymentConfirmationService confirmation;
	private final AuditLog auditLog;
	private final WebhookSignature signature;

	public PaymentWebhookService(PaymentGateway gateway, PaymentRoutingRepository routing,
			PaymentConfirmationService confirmation, AuditLog auditLog, PaymentProperties properties) {
		this.gateway = gateway;
		this.routing = routing;
		this.confirmation = confirmation;
		this.auditLog = auditLog;
		this.signature = new WebhookSignature(properties.mercadopago().webhookSecret(),
				properties.mercadopago().signatureTolerance());
	}

	/**
	 * @param type tipo do recurso notificado: {@code order} (Pix) ou {@code payment} (cartão)
	 * @throws UnauthorizedException se a assinatura não confere (401)
	 */
	public void handle(String type, String dataId, String signatureHeader, String requestId) {
		if (!signature.valid(signatureHeader, requestId, dataId, Instant.now())) {
			auditLog.recordFailure(AuditStream.installation(), CreditsAuditOperation.NOTIFICACAO_PAGAMENTO, null, null,
					"ASSINATURA_INVALIDA");
			throw new UnauthorizedException("NOTIFICACAO_INVALIDA", "Assinatura da notificação inválida.");
		}
		if (!"payment".equals(type) && !"order".equals(type)) {
			return;
		}
		Optional<ProviderPayment> payment = gateway.findPayment(dataId);
		if (payment.isEmpty() || payment.get().purchaseId() == null) {
			unknown();
			return;
		}
		UUID purchaseId = payment.get().purchaseId();
		Optional<UUID> organization = routing.organizationOf(purchaseId);
		if (organization.isEmpty()) {
			unknown();
			return;
		}
		OrganizationContext.runAs(new OrganizationContext(organization.get(), Role.ADMINISTRADOR),
				() -> confirmation.confirm(purchaseId, payment.get()));
	}

	private void unknown() {
		auditLog.recordFailure(AuditStream.installation(), CreditsAuditOperation.NOTIFICACAO_PAGAMENTO, null, null,
				"PEDIDO_INEXISTENTE");
	}

}
