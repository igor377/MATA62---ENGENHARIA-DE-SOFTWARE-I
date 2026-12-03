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

/** Participação de um usuário numa organização. Só o papel muda; o banco recusa o resto. */
@Entity
@Table(name = "membro_organizacao")
public class Membership {

	@Id
	private UUID id;

	@Column(name = "organizacao_id", nullable = false, updatable = false)
	private UUID organizationId;

	@Column(name = "usuario_id", nullable = false, updatable = false)
	private UUID userId;

	@Enumerated(EnumType.STRING)
	@Column(name = "papel", nullable = false, length = 20)
	private Role role;

	@Column(name = "entrou_em", nullable = false, updatable = false)
	private Instant joinedAt;

	protected Membership() {
	}

	public Membership(UUID organizationId, UUID userId, Role role, Instant now) {
		this.id = UUID.randomUUID();
		this.organizationId = Objects.requireNonNull(organizationId);
		this.userId = Objects.requireNonNull(userId);
		this.role = Objects.requireNonNull(role);
		this.joinedAt = now.truncatedTo(ChronoUnit.MICROS);
	}

	public void changeRole(Role role) {
		this.role = Objects.requireNonNull(role);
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

	public Role getRole() {
		return role;
	}

	public Instant getJoinedAt() {
		return joinedAt;
	}

}
