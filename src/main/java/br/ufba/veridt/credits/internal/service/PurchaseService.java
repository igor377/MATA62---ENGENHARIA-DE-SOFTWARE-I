package br.ufba.veridt.credits.internal.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.validation.annotation.Validated;

import br.ufba.veridt.credits.internal.audit.CreditsAuditOperation;
import br.ufba.veridt.credits.IdempotencyKeyConflictException;
import br.ufba.veridt.credits.internal.domain.CreditPackage;
import br.ufba.veridt.credits.internal.domain.Purchase;
import br.ufba.veridt.credits.internal.dto.PaymentPageResponse;
import br.ufba.veridt.credits.internal.dto.PaymentResponse;
import br.ufba.veridt.credits.internal.dto.PurchaseRequest;
import br.ufba.veridt.credits.internal.exception.PackageUnavailableException;
import br.ufba.veridt.credits.internal.exception.PurchaseNotFoundException;
import br.ufba.veridt.credits.internal.gateway.PaymentGateway;
import br.ufba.veridt.credits.internal.gateway.PaymentSession;
import br.ufba.veridt.credits.internal.gateway.PaymentStart;
import br.ufba.veridt.credits.internal.mapper.CreditsMapper;
import br.ufba.veridt.credits.internal.repository.CreditPackageRepository;
import br.ufba.veridt.credits.internal.repository.PurchaseRepository;
import br.ufba.veridt.shared.audit.AuditLog;
import jakarta.validation.Valid;

/**
 * Pedidos de compra (CRE-03), da organização ativa (TEN-03). O valor vem do pacote, no servidor. A mesma chave de
 * idempotência do mesmo usuário devolve o pedido já criado, inclusive quando duas requisições chegam juntas; repetida
 * em outra organização, é recusada (409).
 */
@Service
@Validated
public class PurchaseService {

	private final CreditPackageRepository packages;
	private final PurchaseRepository purchases;
	private final PaymentGateway gateway;
	private final CreditsMapper mapper;
	private final AuditLog auditLog;
	private final TransactionTemplate transaction;
	private final TransactionTemplate readOnly;

	public PurchaseService(CreditPackageRepository packages, PurchaseRepository purchases, PaymentGateway gateway,
			CreditsMapper mapper, AuditLog auditLog, PlatformTransactionManager transactionManager) {
		this.packages = packages;
		this.purchases = purchases;
		this.gateway = gateway;
		this.mapper = mapper;
		this.auditLog = auditLog;
		this.transaction = new TransactionTemplate(transactionManager);
		this.readOnly = new TransactionTemplate(transactionManager);
		this.readOnly.setReadOnly(true);
	}

	public PurchaseResult create(UUID organizationId, UUID userId, String idempotencyKey,
			@Valid PurchaseRequest request) {
		Optional<PurchaseResult> repeated = existing(organizationId, userId, idempotencyKey);
		if (repeated.isPresent()) {
			return repeated.get();
		}
		try {
			return new PurchaseResult(transaction.execute(status -> newPurchase(organizationId, userId, idempotencyKey, request)),
					true);
		}
		catch (DataIntegrityViolationException ex) {
			// Outra requisição com a mesma chave criou o pedido entre a consulta e a gravação. Se ele não aparece, é de
			// outra organização: o RLS só mostra os pedidos da ativa.
			return existing(organizationId, userId, idempotencyKey).orElseThrow(() -> isKeyViolation(ex)
					? new IdempotencyKeyConflictException() : ex);
		}
	}

	@Transactional(readOnly = true)
	public PaymentResponse find(UUID organizationId, UUID purchaseId) {
		return purchases.findByIdAndOrganizationId(purchaseId, organizationId)
			.map(mapper::toResponse)
			.orElseThrow(PurchaseNotFoundException::new);
	}

	@Transactional(readOnly = true)
	public PaymentPageResponse list(UUID organizationId, int page, int size) {
		return mapper.toPage(
				purchases.findByOrganizationIdOrderByCreatedAtDesc(organizationId, PageRequest.of(page, size)));
	}

	/** Numa transação própria, que informa a organização ativa ao banco: fora dela o RLS não mostra nenhum pedido. */
	private Optional<PurchaseResult> existing(UUID organizationId, UUID userId, String idempotencyKey) {
		return readOnly.execute(status -> purchases.findByUserIdAndIdempotencyKey(userId, idempotencyKey)).map(purchase -> {
			if (!organizationId.equals(purchase.getOrganizationId())) {
				throw new IdempotencyKeyConflictException();
			}
			return new PurchaseResult(mapper.toResponse(purchase), false);
		});
	}

	private static boolean isKeyViolation(DataIntegrityViolationException ex) {
		return ex.getMessage() != null && ex.getMessage().contains("pedido_credito_idempotencia_uk");
	}

	/** TODO CRE-04: com o provedor real, chamar o gateway depois do commit e com timeout. */
	private PaymentResponse newPurchase(UUID organizationId, UUID userId, String idempotencyKey,
			PurchaseRequest request) {
		CreditPackage creditPackage = packages.findByCodeAndActiveTrue(request.packageId())
			.orElseThrow(PackageUnavailableException::new);
		Purchase purchase = new Purchase(organizationId, userId, idempotencyKey, creditPackage, request.method(),
				mapper.toBilling(request.billing()), Instant.now().truncatedTo(ChronoUnit.MICROS));
		purchases.saveAndFlush(purchase);

		PaymentSession session = gateway.start(new PaymentStart(purchase.getId(), purchase.getMethod(),
				purchase.getTotalPrice(), "Veridt - pacote " + purchase.getPackageName()));
		PaymentSession.PixCharge pix = session.pix();
		purchase.attachPayment(session.externalId(), session.checkoutUrl(), pix == null ? null : pix.copyPaste(),
				pix == null ? null : pix.qrCodeImage(), pix == null ? null : pix.expiresAt());

		auditLog.recordSuccess(CreditsAuditOperation.PEDIDO_CRIADO, userId, purchase.getId());
		return mapper.toResponse(purchase);
	}

}
