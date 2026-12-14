package br.ufba.veridt.credits.internal.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import br.ufba.veridt.credits.internal.domain.PaymentMethod;
import br.ufba.veridt.credits.internal.domain.Purchase;
import br.ufba.veridt.credits.internal.domain.PurchaseStatus;
import br.ufba.veridt.credits.internal.gateway.PaymentGateway;
import br.ufba.veridt.credits.internal.gateway.PaymentUnavailableException;
import br.ufba.veridt.credits.internal.gateway.ProviderPayment;
import br.ufba.veridt.credits.internal.gateway.ProviderPaymentState;
import br.ufba.veridt.credits.internal.repository.PurchaseRepository;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.OrganizationTasks;
import br.ufba.veridt.shared.tenancy.Role;

/**
 * Reconciliação dos pedidos pendentes (CRE-06), a cada {@code veridt.payment.reconciliation-interval}. Lê os pendentes
 * de cada organização na transação dela (P16) e consulta o provedor fora de transação: pagamento que o webhook perdeu
 * é confirmado; pedido vencido e ainda sem pagamento expira. Provedor fora do ar: nada expira nesta rodada, porque o
 * pagamento pode ter acontecido.
 */
@Component
public class PaymentReconciliationTask {

	private static final Logger log = LoggerFactory.getLogger(PaymentReconciliationTask.class);

	private final PurchaseRepository purchases;
	private final PaymentGateway gateway;
	private final PaymentConfirmationService confirmation;
	private final OrganizationTasks organizations;

	public PaymentReconciliationTask(PurchaseRepository purchases, PaymentGateway gateway,
			PaymentConfirmationService confirmation, OrganizationTasks organizations) {
		this.purchases = purchases;
		this.gateway = gateway;
		this.confirmation = confirmation;
		this.organizations = organizations;
	}

	@Scheduled(fixedDelayString = "${veridt.payment.reconciliation-interval}",
			initialDelayString = "${veridt.payment.reconciliation-interval}")
	public void run() {
		Map<UUID, List<Pending>> pending = new LinkedHashMap<>();
		organizations.forEachOrganization(organizationId -> pending.put(organizationId,
				new ArrayList<>(purchases
					.findTop50ByOrganizationIdAndStatusOrderByCreatedAtAsc(organizationId, PurchaseStatus.PENDENTE)
					.stream()
					.map(Pending::of)
					.toList())));
		pending.forEach((organizationId, list) -> list.forEach(purchase -> reconcile(organizationId, purchase)));
	}

	private void reconcile(UUID organizationId, Pending purchase) {
		Optional<ProviderPayment> payment;
		try {
			payment = gateway.findByPurchase(purchase.id(), purchase.method(), purchase.createdAt());
		}
		catch (PaymentUnavailableException ex) {
			log.warn("Reconciliação do pedido {} adiada: provedor indisponível", purchase.id());
			return;
		}
		boolean expired = purchase.expiresAt() != null && purchase.expiresAt().isBefore(Instant.now());
		OrganizationContext.runAs(new OrganizationContext(organizationId, Role.ADMINISTRADOR), () -> {
			if (payment.isPresent() && payment.get().state() != ProviderPaymentState.PENDENTE) {
				confirmation.confirm(purchase.id(), payment.get());
			}
			if (expired && (payment.isEmpty() || payment.get().state() != ProviderPaymentState.APROVADO)) {
				// Se o confirm acima já decidiu o pedido, expire não faz nada (só age sobre pendentes).
				confirmation.expire(purchase.id());
			}
		});
	}

	private record Pending(UUID id, PaymentMethod method, Instant createdAt, Instant expiresAt) {

		static Pending of(Purchase purchase) {
			return new Pending(purchase.getId(), purchase.getMethod(), purchase.getCreatedAt(),
					purchase.getExpiresAt());
		}

	}

}
