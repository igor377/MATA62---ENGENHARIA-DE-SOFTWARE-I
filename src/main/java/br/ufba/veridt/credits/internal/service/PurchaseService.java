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
import br.ufba.veridt.credits.internal.config.PaymentProperties;
import br.ufba.veridt.credits.internal.domain.PaymentMethod;
import br.ufba.veridt.credits.internal.domain.Purchase;
import br.ufba.veridt.credits.internal.domain.PurchaseStatus;
import br.ufba.veridt.credits.internal.dto.PaymentPageResponse;
import br.ufba.veridt.credits.internal.dto.PaymentResponse;
import br.ufba.veridt.credits.internal.dto.PurchaseRequest;
import br.ufba.veridt.credits.internal.exception.PackageUnavailableException;
import br.ufba.veridt.credits.internal.exception.PurchaseNotFoundException;
import br.ufba.veridt.credits.internal.exception.PurchaseUnavailableException;
import br.ufba.veridt.credits.internal.gateway.PaymentGateway;
import br.ufba.veridt.credits.internal.gateway.PaymentSession;
import br.ufba.veridt.credits.internal.gateway.PaymentStart;
import br.ufba.veridt.credits.internal.mapper.CreditsMapper;
import br.ufba.veridt.credits.internal.repository.CreditPackageRepository;
import br.ufba.veridt.credits.internal.repository.PaymentRoutingRepository;
import br.ufba.veridt.credits.internal.repository.PurchaseRepository;
import br.ufba.veridt.shared.audit.AuditLog;
import jakarta.validation.Valid;

/**
 * Pedidos de compra (CRE-03), da organização ativa (TEN-03). O valor vem do pacote, no servidor. A mesma chave de
 * idempotência do mesmo usuário devolve o pedido já criado, inclusive quando duas requisições chegam juntas; repetida
 * em outra organização, é recusada (409).
 * <p>
 * O provedor é chamado depois do commit do pedido, fora de transação (CRE-04): uma conexão do banco não fica presa
 * esperando o Mercado Pago. Se ele não responder, a requisição devolve 503 e o pedido continua pendente, sem cobrança;
 * repetir com a mesma chave tenta a cobrança de novo (o ID do pedido é a chave de idempotência no provedor).
 */
@Service
@Validated
public class PurchaseService {

	private final CreditPackageRepository packages;
	private final PurchaseRepository purchases;
	private final PaymentRoutingRepository routing;
	private final PaymentGateway gateway;
	private final PaymentProperties properties;
	private final CreditsMapper mapper;
	private final AuditLog auditLog;
	private final TransactionTemplate transaction;
	private final TransactionTemplate readOnly;

	public PurchaseService(CreditPackageRepository packages, PurchaseRepository purchases,
			PaymentRoutingRepository routing, PaymentGateway gateway, PaymentProperties properties,
			CreditsMapper mapper, AuditLog auditLog, PlatformTransactionManager transactionManager) {
		this.packages = packages;
		this.purchases = purchases;
		this.routing = routing;
		this.gateway = gateway;
		this.properties = properties;
		this.mapper = mapper;
		this.auditLog = auditLog;
		this.transaction = new TransactionTemplate(transactionManager);
		this.readOnly = new TransactionTemplate(transactionManager);
		this.readOnly.setReadOnly(true);
	}

	public PurchaseResult create(UUID organizationId, UUID userId, String idempotencyKey,
			@Valid PurchaseRequest request) {
		if (properties.contract()) {
			throw new PurchaseUnavailableException();
		}
		Optional<PurchaseResult> repeated = existing(organizationId, userId, idempotencyKey);
		if (repeated.isPresent()) {
			return withPayment(organizationId, repeated.get());
		}
		UUID purchaseId;
		try {
			purchaseId = transaction.execute(status -> newPurchase(organizationId, userId, idempotencyKey, request));
		}
		catch (DataIntegrityViolationException ex) {
			// Outra requisição com a mesma chave criou o pedido entre a consulta e a gravação. Se ele não aparece, é de
			// outra organização: o RLS só mostra os pedidos da ativa.
			PurchaseResult other = existing(organizationId, userId, idempotencyKey).orElseThrow(() -> isKeyViolation(ex)
					? new IdempotencyKeyConflictException() : ex);
			return withPayment(organizationId, other);
		}
		return new PurchaseResult(startPayment(organizationId, purchaseId), true);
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

	/** Pedido repetido cuja cobrança não chegou a ser criada (provedor fora do ar na primeira vez): tenta de novo. */
	private PurchaseResult withPayment(UUID organizationId, PurchaseResult result) {
		PaymentResponse payment = result.payment();
		if (payment.status() != PurchaseStatus.PENDENTE || payment.pix() != null || payment.checkoutUrl() != null) {
			return result;
		}
		return new PurchaseResult(startPayment(organizationId, payment.id()), result.created());
	}

	private static boolean isKeyViolation(DataIntegrityViolationException ex) {
		return ex.getMessage() != null && ex.getMessage().contains("pedido_credito_idempotencia_uk");
	}

	private UUID newPurchase(UUID organizationId, UUID userId, String idempotencyKey, PurchaseRequest request) {
		CreditPackage creditPackage = packages.findByCodeAndActiveTrue(request.packageId())
			.orElseThrow(PackageUnavailableException::new);
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		Instant expiresAt = now.plus(
				request.method() == PaymentMethod.PIX ? properties.pixValidity() : properties.checkoutValidity());
		Purchase purchase = new Purchase(organizationId, userId, idempotencyKey, creditPackage, request.method(),
				mapper.toBilling(request.billing()), now, expiresAt);
		purchases.saveAndFlush(purchase);
		routing.insert(purchase.getId(), organizationId, now);
		auditLog.recordSuccess(CreditsAuditOperation.PEDIDO_CRIADO, userId, purchase.getId());
		return purchase.getId();
	}

	/** Cria a cobrança no provedor, fora de transação, e guarda o resultado no pedido. */
	private PaymentResponse startPayment(UUID organizationId, UUID purchaseId) {
		PaymentStart start = readOnly.execute(status -> {
			Purchase purchase = purchases.findByIdAndOrganizationId(purchaseId, organizationId)
				.orElseThrow(PurchaseNotFoundException::new);
			return new PaymentStart(purchase.getId(), purchase.getMethod(), purchase.getTotalPrice(),
					"Veridt - pacote " + purchase.getPackageName(), purchase.getExpiresAt(),
					new PaymentStart.Payer(purchase.getBilling().getFullName(), purchase.getBilling().getEmail(),
							purchase.getBilling().getCpf()));
		});
		PaymentSession session = gateway.start(start);
		return transaction.execute(status -> {
			Purchase purchase = purchases.findForUpdate(purchaseId).orElseThrow(PurchaseNotFoundException::new);
			// Duas tentativas simultâneas: a primeira a gravar vale (o provedor devolveu a mesma cobrança às duas).
			if (!purchase.hasPayment()) {
				PaymentSession.PixCharge pix = session.pix();
				purchase.attachPayment(session.externalId(), session.checkoutUrl(),
						pix == null ? null : pix.copyPaste(), pix == null ? null : pix.qrCodeImage(),
						pix == null ? null : pix.expiresAt());
			}
			return mapper.toResponse(purchase);
		});
	}

}
