package br.ufba.veridt.credits.internal.service;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import br.ufba.veridt.credits.internal.audit.CreditsAuditOperation;
import br.ufba.veridt.credits.internal.config.PaymentProperties;
import br.ufba.veridt.credits.internal.repository.PurchaseRepository;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.shared.audit.AuditStream;
import br.ufba.veridt.shared.tenancy.OrganizationTasks;

/**
 * Retenção dos dados de faturamento (PRIV-01, P10): passado {@code veridt.payment.billing-retention}, o pedido continua
 * no histórico, mas sem nome, e-mail, telefone, CPF nem endereço. Cada organização é tratada na própria transação
 * (P16).
 */
@Component
public class BillingRetentionTask {

	private final PurchaseRepository purchases;
	private final OrganizationTasks organizations;
	private final PaymentProperties properties;
	private final AuditLog auditLog;

	public BillingRetentionTask(PurchaseRepository purchases, OrganizationTasks organizations,
			PaymentProperties properties, AuditLog auditLog) {
		this.purchases = purchases;
		this.organizations = organizations;
		this.properties = properties;
		this.auditLog = auditLog;
	}

	@Scheduled(fixedDelayString = "${veridt.payment.billing-retention-interval}",
			initialDelayString = "${veridt.payment.billing-retention-interval}")
	public void run() {
		Instant limit = ZonedDateTime.now(ZoneOffset.UTC).minus(properties.billingRetention()).toInstant();
		organizations.forEachOrganization(organizationId -> {
			int anonymized = purchases.anonymizeBillingOlderThan(organizationId, limit);
			if (anonymized > 0) {
				auditLog.recordSuccess(AuditStream.current(), CreditsAuditOperation.ANONIMIZACAO_FATURAMENTO, null, null,
						"PEDIDOS:" + anonymized);
			}
		});
	}

}
