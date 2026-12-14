package br.ufba.veridt.organization.internal.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Organização, dona dos recursos (ADR-0003). O banco garante ao menos um administrador e, na pessoal, só o dono como
 * membro; a verificação roda no commit, então a organização e os membros entram na mesma transação.
 */
@Entity
@Table(name = "organizacao")
public class Organization {

	@Id
	private UUID id;

	@Enumerated(EnumType.STRING)
	@Column(name = "tipo", nullable = false, length = 20, updatable = false)
	private OrganizationType type;

	@Column(name = "nome", length = 150)
	private String name;

	@Column(name = "usuario_pessoal_id", updatable = false)
	private UUID personalUserId;

	@Column(name = "criado_em", nullable = false, updatable = false)
	private Instant createdAt;

	/** Preenchido só pelo dono do banco, quando a organização é levada para outra instalação (TEN-11). */
	@Column(name = "desativada_em", insertable = false, updatable = false)
	private Instant deactivatedAt;

	protected Organization() {
	}

	private Organization(OrganizationType type, String name, UUID personalUserId, Instant now) {
		this(UUID.randomUUID(), type, name, personalUserId, now);
	}

	private Organization(UUID id, OrganizationType type, String name, UUID personalUserId, Instant now) {
		this.id = Objects.requireNonNull(id);
		this.type = type;
		this.name = name;
		this.personalUserId = personalUserId;
		this.createdAt = now.truncatedTo(ChronoUnit.MICROS);
	}

	/** Organização pessoal do usuário, sem nome: a interface a exibe como "Pessoal". */
	public static Organization personal(UUID userId, Instant now) {
		return new Organization(OrganizationType.PESSOAL, null, Objects.requireNonNull(userId), now);
	}

	/** Escritório ou instituição pública, com vários membros. */
	public static Organization shared(OrganizationType type, String name, Instant now) {
		if (type == OrganizationType.PESSOAL) {
			throw new IllegalArgumentException("Use Organization.personal para a organização pessoal");
		}
		return new Organization(type, Objects.requireNonNull(name), null, now);
	}

	/**
	 * A organização de uma instalação dedicada (TEN-09), com o ID fixo da configuração. Só ela pode ser instituição
	 * pública; o banco confere (V15).
	 */
	public static Organization installation(UUID id, OrganizationType type, String name, Instant now) {
		if (type == OrganizationType.PESSOAL) {
			throw new IllegalArgumentException("A organização da instalação não é pessoal");
		}
		return new Organization(id, type, Objects.requireNonNull(name), null, now);
	}

	public UUID getId() {
		return id;
	}

	public OrganizationType getType() {
		return type;
	}

	public String getName() {
		return name;
	}

	public UUID getPersonalUserId() {
		return personalUserId;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

}
