package br.ufba.veridt.credits.internal.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.validation.annotation.Validated;

import br.ufba.veridt.credits.CreditLedger;
import br.ufba.veridt.credits.CreditOrigin;
import br.ufba.veridt.credits.IdempotencyKeyConflictException;
import br.ufba.veridt.credits.internal.audit.CreditsAuditOperation;
import br.ufba.veridt.credits.internal.config.PaymentProperties;
import br.ufba.veridt.credits.internal.dto.ContractGrantRequest;
import br.ufba.veridt.credits.internal.dto.ContractGrantResponse;
import br.ufba.veridt.credits.internal.repository.ContractGrantRepository;
import br.ufba.veridt.shared.audit.AuditLog;
import jakarta.validation.Valid;

/**
 * Créditos por contrato (IMP-02, P19): na instalação dedicada não há compra; o administrador concede créditos como cota
 * interna da instituição, pelo mesmo extrato ({@link CreditLedger}, origem {@code CONTRATO}) e auditados. A Veridt
 * fatura pelo consumo contado no serviço de assinatura, não por este saldo. A mesma chave de idempotência do mesmo
 * administrador devolve a concessão já feita.
 */
@Service
@Validated
@ConditionalOnProperty(name = "veridt.payment.provider", havingValue = PaymentProperties.CONTRACT)
public class ContractCreditService {

	private final ContractGrantRepository grants;
	private final CreditLedger ledger;
	private final AuditLog auditLog;
	private final TransactionTemplate transaction;

	public ContractCreditService(ContractGrantRepository grants, CreditLedger ledger, AuditLog auditLog,
			PlatformTransactionManager transactionManager) {
		this.grants = grants;
		this.ledger = ledger;
		this.auditLog = auditLog;
		this.transaction = new TransactionTemplate(transactionManager);
	}

	/** @return a concessão e se ela foi criada agora */
	public GrantResult grant(UUID organizationId, UUID userId, String idempotencyKey,
			@Valid ContractGrantRequest request) {
		try {
			return transaction.execute(status -> existing(organizationId, userId, idempotencyKey)
				.map(grant -> new GrantResult(grant, false))
				.orElseGet(() -> new GrantResult(create(organizationId, userId, idempotencyKey, request), true)));
		}
		catch (DataIntegrityViolationException ex) {
			// Outra requisição com a mesma chave gravou primeiro; se ela não aparece, é de outra organização (RLS).
			return transaction.execute(status -> existing(organizationId, userId, idempotencyKey))
				.map(grant -> new GrantResult(grant, false))
				.orElseThrow(IdempotencyKeyConflictException::new);
		}
	}

	@Transactional(readOnly = true)
	public List<ContractGrantResponse> latest(UUID organizationId) {
		return grants.latest(organizationId, 50);
	}

	private Optional<ContractGrantResponse> existing(UUID organizationId, UUID userId, String idempotencyKey) {
		return grants.findByKey(userId, idempotencyKey).map(grant -> {
			if (!organizationId.equals(grant.organizationId())) {
				throw new IdempotencyKeyConflictException();
			}
			return grant.response();
		});
	}

	private ContractGrantResponse create(UUID organizationId, UUID userId, String idempotencyKey,
			ContractGrantRequest request) {
		UUID id = UUID.randomUUID();
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		String justification = request.justification().strip();
		grants.insert(id, organizationId, userId, request.quantity(), justification, idempotencyKey, now);
		ledger.credit(organizationId, userId, request.quantity(), CreditOrigin.CONTRATO, id, "contrato:" + id);
		auditLog.recordSuccess(CreditsAuditOperation.CREDITOS_CONCEDIDOS_CONTRATO, userId, id);
		return new ContractGrantResponse(id, request.quantity(), justification, userId, now);
	}

	public record GrantResult(ContractGrantResponse grant, boolean created) {
	}

}
