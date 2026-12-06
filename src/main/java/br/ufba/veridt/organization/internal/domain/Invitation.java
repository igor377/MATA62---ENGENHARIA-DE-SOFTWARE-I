package br.ufba.veridt.organization.internal.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import br.ufba.veridt.shared.tenancy.Role;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Convite para uma organização (ORG-05, P20). Guarda só o hash do token. Pendente até ser aceito ou revogado; depois
 * da validade, continua pendente no banco mas não pode mais ser aceito.
 */
@Entity
@Table(name = "convite_organizacao")
public class Invitation {

	@Id
	private UUID id;

	@Column(name = "organizacao_id", nullable = false, updatable = false)
	private UUID organizationId;

	@Column(name = "email", nullable = false, length = 254, updatable = false)
	private String email;

	@Enumerated(EnumType.STRING)
	@Column(name = "papel", nullable = false, length = 20, updatable = false)
	private Role role;

	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(name = "token_hash", nullable = false, length = 64, updatable = false)
	private String tokenHash;

	@Column(name = "criado_por", updatable = false)
	private UUID createdBy;

	@Column(name = "criado_em", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "expira_em", nullable = false, updatable = false)
	private Instant expiresAt;

	@Column(name = "aceito_em")
	private Instant acceptedAt;

	@Column(name = "aceito_por")
	private UUID acceptedBy;

	@Column(name = "revogado_em")
	private Instant revokedAt;

	protected Invitation() {
	}

	public Invitation(UUID organizationId, String email, Role role, String tokenHash, UUID createdBy, Instant now,
			Duration validity) {
		this.id = UUID.randomUUID();
		this.organizationId = Objects.requireNonNull(organizationId);
		this.email = normalizeEmail(email);
		this.role = Objects.requireNonNull(role);
		this.tokenHash = Objects.requireNonNull(tokenHash);
		this.createdBy = createdBy;
		this.createdAt = now.truncatedTo(ChronoUnit.MICROS);
		this.expiresAt = this.createdAt.plus(validity);
	}

	/** Igual ao {@code User.normalizeEmail}: comparado sem diferenciar maiúsculas. */
	public static String normalizeEmail(String email) {
		return email.strip().toLowerCase(Locale.ROOT);
	}

	public boolean isPending() {
		return acceptedAt == null && revokedAt == null;
	}

	public boolean isUsable(Instant now) {
		return isPending() && now.isBefore(expiresAt);
	}

	public boolean isExpired(Instant now) {
		return !now.isBefore(expiresAt);
	}

	public void accept(UUID userId, Instant now) {
		this.acceptedAt = now.truncatedTo(ChronoUnit.MICROS);
		this.acceptedBy = Objects.requireNonNull(userId);
	}

	public void revoke(Instant now) {
		this.revokedAt = now.truncatedTo(ChronoUnit.MICROS);
	}

	public UUID getId() {
		return id;
	}

	public UUID getOrganizationId() {
		return organizationId;
	}

	public String getEmail() {
		return email;
	}

	public Role getRole() {
		return role;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

}
