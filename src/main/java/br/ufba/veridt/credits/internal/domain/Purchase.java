package br.ufba.veridt.credits.internal.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Pedido de compra de um pacote (CRE-03). Guarda uma cópia do pacote, que não muda se o pacote mudar depois, e o valor
 * total calculado no servidor. Sai de {@code PENDENTE} uma única vez.
 */
@Entity
@Table(name = "pedido_credito")
public class Purchase {

	@Id
	private UUID id;

	/** Dona do pedido (TEN-03). Anulável no banco só por compatibilidade com a versão anterior (ADR-0006). */
	@Column(name = "organizacao_id")
	private UUID organizationId;

	/** Membro que fez o pedido. */
	@Column(name = "usuario_id", nullable = false)
	private UUID userId;

	@Column(name = "chave_idempotencia", nullable = false, length = 100)
	private String idempotencyKey;

	@Column(name = "pacote_id", nullable = false)
	private UUID packageId;

	@Column(name = "pacote_codigo", nullable = false, length = 20)
	private String packageCode;

	@Column(name = "pacote_nome", nullable = false, length = 60)
	private String packageName;

	@Column(name = "creditos", nullable = false)
	private int credits;

	@Column(name = "valor_por_credito", nullable = false, precision = 10, scale = 2)
	private BigDecimal pricePerCredit;

	@Column(name = "valor_total", nullable = false, precision = 12, scale = 2)
	private BigDecimal totalPrice;

	@Enumerated(EnumType.STRING)
	@Column(name = "metodo", nullable = false, length = 20)
	private PaymentMethod method;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 20)
	private PurchaseStatus status;

	@Column(name = "pagamento_externo_id", length = 100, unique = true)
	private String externalPaymentId;

	@Column(name = "checkout_url", length = 2048)
	private String checkoutUrl;

	@Column(name = "pix_copia_cola")
	private String pixCopyPaste;

	@Column(name = "pix_qr_code")
	private String pixQrCodeImage;

	@Column(name = "pix_expira_em")
	private Instant pixExpiresAt;

	/** Prazo para pagar; vencido e ainda pendente no provedor, a reconciliação expira o pedido (CRE-06). */
	@Column(name = "expira_em")
	private Instant expiresAt;

	/** ID do pagamento no provedor; no cartão é diferente do ID da preferência ({@code pagamento_externo_id}). */
	@Column(name = "pagamento_provedor_id", length = 100)
	private String providerPaymentId;

	@Embedded
	private BillingInfo billing;

	@Column(name = "criado_em", nullable = false)
	private Instant createdAt;

	@Column(name = "decidido_em")
	private Instant decidedAt;

	protected Purchase() {
	}

	public Purchase(UUID organizationId, UUID userId, String idempotencyKey, CreditPackage creditPackage,
			PaymentMethod method, BillingInfo billing, Instant now, Instant expiresAt) {
		this.id = UUID.randomUUID();
		this.organizationId = organizationId;
		this.userId = userId;
		this.idempotencyKey = idempotencyKey;
		this.packageId = creditPackage.getId();
		this.packageCode = creditPackage.getCode();
		this.packageName = creditPackage.getName();
		this.credits = creditPackage.getCredits();
		this.pricePerCredit = creditPackage.getPricePerCredit();
		this.totalPrice = creditPackage.totalPrice();
		this.method = method;
		this.status = PurchaseStatus.PENDENTE;
		this.billing = billing;
		this.createdAt = now;
		this.expiresAt = expiresAt;
	}

	public void attachPayment(String externalPaymentId, String checkoutUrl, String pixCopyPaste,
			String pixQrCodeImage, Instant pixExpiresAt) {
		this.externalPaymentId = externalPaymentId;
		this.checkoutUrl = checkoutUrl;
		this.pixCopyPaste = pixCopyPaste;
		this.pixQrCodeImage = pixQrCodeImage;
		this.pixExpiresAt = pixExpiresAt;
	}

	public boolean hasPayment() {
		return externalPaymentId != null;
	}

	public void recordProviderPayment(String providerPaymentId) {
		this.providerPaymentId = providerPaymentId;
	}

	public boolean isPending() {
		return status == PurchaseStatus.PENDENTE;
	}

	public void approve(Instant now) {
		decide(PurchaseStatus.APROVADO, now);
	}

	public void reject(Instant now) {
		decide(PurchaseStatus.RECUSADO, now);
	}

	/** Pendente e vencido (CRE-06): não concede créditos. */
	public void expire(Instant now) {
		decide(PurchaseStatus.EXPIRADO, now);
	}

	public boolean isExpired() {
		return status == PurchaseStatus.EXPIRADO;
	}

	/**
	 * O provedor confirmou o pagamento de um pedido já expirado (Pix pago no limite): o dinheiro entrou, então os
	 * créditos são concedidos.
	 */
	public void approveAfterExpiry(Instant now) {
		if (!isExpired()) {
			throw new IllegalStateException("O pedido não está expirado");
		}
		this.status = PurchaseStatus.APROVADO;
		this.decidedAt = now;
	}

	private void decide(PurchaseStatus decision, Instant now) {
		if (!isPending()) {
			throw new IllegalStateException("O pedido já foi decidido");
		}
		this.status = decision;
		this.decidedAt = now;
	}

	public UUID getId() {
		return id;
	}

	public UUID getOrganizationId() {
		return organizationId;
	}

	public UUID getUserId() {
		return userId;
	}

	public String getPackageCode() {
		return packageCode;
	}

	public String getPackageName() {
		return packageName;
	}

	public int getCredits() {
		return credits;
	}

	public BigDecimal getPricePerCredit() {
		return pricePerCredit;
	}

	public BigDecimal getTotalPrice() {
		return totalPrice;
	}

	public PaymentMethod getMethod() {
		return method;
	}

	public PurchaseStatus getStatus() {
		return status;
	}

	public String getExternalPaymentId() {
		return externalPaymentId;
	}

	public String getCheckoutUrl() {
		return checkoutUrl;
	}

	public String getPixCopyPaste() {
		return pixCopyPaste;
	}

	public String getPixQrCodeImage() {
		return pixQrCodeImage;
	}

	public Instant getPixExpiresAt() {
		return pixExpiresAt;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

	public String getProviderPaymentId() {
		return providerPaymentId;
	}

	public BillingInfo getBilling() {
		return billing;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getDecidedAt() {
		return decidedAt;
	}

}
