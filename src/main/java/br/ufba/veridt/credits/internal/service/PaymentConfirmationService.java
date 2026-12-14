package br.ufba.veridt.credits.internal.service;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.ufba.veridt.credits.CreditLedger;
import br.ufba.veridt.credits.CreditOrigin;
import br.ufba.veridt.credits.internal.audit.CreditsAuditOperation;
import br.ufba.veridt.credits.internal.domain.PaymentMethod;
import br.ufba.veridt.credits.internal.domain.Purchase;
import br.ufba.veridt.credits.internal.gateway.ProviderPayment;
import br.ufba.veridt.credits.internal.gateway.ProviderPaymentState;
import br.ufba.veridt.credits.internal.dto.PaymentResponse;
import br.ufba.veridt.credits.internal.exception.PurchaseNotFoundException;
import br.ufba.veridt.credits.internal.mapper.CreditsMapper;
import br.ufba.veridt.credits.internal.repository.PurchaseRepository;
import br.ufba.veridt.notification.EmailRequested;
import br.ufba.veridt.notification.EmailType;
import br.ufba.veridt.shared.audit.AuditLog;

/**
 * Aplica o resultado de um pagamento. O webhook (CRE-05) e a reconciliação (CRE-06) chamarão {@link #confirm}; não há
 * rota pública que o exponha. Tudo em uma transação: o pedido é decidido, os créditos concedidos e o e-mail pedido
 * juntos, ou nada acontece. Confirmações repetidas não têm efeito.
 */
@Service
public class PaymentConfirmationService {

	private final PurchaseRepository purchases;
	private final CreditLedger ledger;
	private final ApplicationEventPublisher events;
	private final CreditsMapper mapper;
	private final AuditLog auditLog;

	public PaymentConfirmationService(PurchaseRepository purchases, CreditLedger ledger,
			ApplicationEventPublisher events, CreditsMapper mapper, AuditLog auditLog) {
		this.purchases = purchases;
		this.ledger = ledger;
		this.events = events;
		this.mapper = mapper;
		this.auditLog = auditLog;
	}

	/**
	 * @return o pedido depois da confirmação
	 * @throws PurchaseNotFoundException se o pedido não existe
	 */
	@Transactional
	public PaymentResponse confirm(UUID purchaseId, boolean approved) {
		Purchase purchase = purchases.findForUpdate(purchaseId).orElseThrow(() -> {
			auditLog.recordFailure(operation(approved), null, "PEDIDO_INEXISTENTE");
			return new PurchaseNotFoundException();
		});
		if (purchase.isPending()) {
			apply(purchase, approved);
		}
		return mapper.toResponse(purchase);
	}

	/**
	 * Aplica o que o provedor respondeu sobre o pagamento (webhook e reconciliação). Quem chama já está na organização
	 * do pedido. Pendente no provedor não muda nada; aprovado com valor diferente do pedido é recusado e auditado; um
	 * pedido expirado que o provedor aprova recebe os créditos, porque o dinheiro entrou.
	 *
	 * @return o pedido depois da confirmação, vazio se não existe
	 */
	@Transactional
	public Optional<PaymentResponse> confirm(UUID purchaseId, ProviderPayment payment) {
		Optional<Purchase> found = purchases.findForUpdate(purchaseId);
		if (found.isEmpty()) {
			auditLog.recordFailure(CreditsAuditOperation.NOTIFICACAO_PAGAMENTO, null, purchaseId, "PEDIDO_INEXISTENTE");
			return Optional.empty();
		}
		Purchase purchase = found.get();
		// No cartão, uma tentativa recusada não encerra o pedido: o cliente pode tentar outro cartão no mesmo checkout
		// até o prazo, e a reconciliação expira o que sobrar. No Pix, cancelado ou recusado é definitivo.
		boolean retryable = payment.state() == ProviderPaymentState.RECUSADO && purchase.getMethod() != PaymentMethod.PIX;
		if (payment.state() == ProviderPaymentState.PENDENTE || retryable) {
			return Optional.of(mapper.toResponse(purchase));
		}
		if (purchase.isPending() || (purchase.isExpired() && payment.state() == ProviderPaymentState.APROVADO)) {
			purchase.recordProviderPayment(payment.id());
			if (payment.state() == ProviderPaymentState.APROVADO
					&& (payment.amount() == null || payment.amount().compareTo(purchase.getTotalPrice()) != 0)) {
				auditLog.recordFailure(CreditsAuditOperation.PAGAMENTO_APROVADO, purchase.getUserId(), purchase.getId(),
						"VALOR_DIVERGENTE");
				if (purchase.isPending()) {
					apply(purchase, false);
				}
			}
			else if (purchase.isExpired()) {
				purchase.approveAfterExpiry(Instant.now().truncatedTo(ChronoUnit.MICROS));
				auditLog.recordSuccess(CreditsAuditOperation.PAGAMENTO_APOS_EXPIRAR, purchase.getUserId(),
						purchase.getId());
				grant(purchase);
			}
			else {
				apply(purchase, payment.state() == ProviderPaymentState.APROVADO);
			}
		}
		return Optional.of(mapper.toResponse(purchase));
	}

	/** Pedido vencido e ainda pendente no provedor (CRE-06): expira sem créditos. */
	@Transactional
	public void expire(UUID purchaseId) {
		purchases.findForUpdate(purchaseId).filter(Purchase::isPending).ifPresent(purchase -> {
			purchase.expire(Instant.now().truncatedTo(ChronoUnit.MICROS));
			auditLog.recordSuccess(CreditsAuditOperation.PEDIDO_EXPIRADO, purchase.getUserId(), purchase.getId());
		});
	}

	/** Simulação de desenvolvimento: só quem está na organização dona do pedido o decide. */
	@Transactional
	public PaymentResponse simulate(UUID organizationId, UUID purchaseId, boolean approved) {
		purchases.findByIdAndOrganizationId(purchaseId, organizationId).orElseThrow(PurchaseNotFoundException::new);
		return confirm(purchaseId, approved);
	}

	private void apply(Purchase purchase, boolean approved) {
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		if (!approved) {
			purchase.reject(now);
			auditLog.recordSuccess(CreditsAuditOperation.PAGAMENTO_RECUSADO, purchase.getUserId(), purchase.getId());
			return;
		}
		purchase.approve(now);
		grant(purchase);
	}

	private void grant(Purchase purchase) {
		// A chave por pedido é uma segunda barreira: mesmo que o status falhasse, o crédito não se repetiria.
		ledger.credit(purchase.getOrganizationId(), purchase.getUserId(), purchase.getCredits(), CreditOrigin.COMPRA, purchase.getId(),
				"pedido:" + purchase.getId());
		events.publishEvent(new EmailRequested(purchase.getBilling().getEmail(), EmailType.COMPRA_CONFIRMADA,
				Map.of("nome", purchase.getBilling().getFullName(), "pacote", purchase.getPackageName(), "creditos",
						String.valueOf(purchase.getCredits()), "valor", reais(purchase.getTotalPrice()))));
		auditLog.recordSuccess(CreditsAuditOperation.PAGAMENTO_APROVADO, purchase.getUserId(), purchase.getId());
		auditLog.recordSuccess(CreditsAuditOperation.CREDITOS_CONCEDIDOS, purchase.getUserId(), purchase.getId());
	}

	private static CreditsAuditOperation operation(boolean approved) {
		return approved ? CreditsAuditOperation.PAGAMENTO_APROVADO : CreditsAuditOperation.PAGAMENTO_RECUSADO;
	}

	/** "R$ 1.225,00". */
	static String reais(BigDecimal value) {
		DecimalFormat format = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.of("pt", "BR")));
		return "R$ " + format.format(value);
	}

}
