package br.ufba.veridt.organization.internal.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

import org.hibernate.annotations.DynamicUpdate;

import br.ufba.veridt.shared.tenancy.Role;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Participação de um usuário numa organização. Só o papel e a última seleção mudam; o banco recusa o resto. O
 * {@code @DynamicUpdate} grava só as colunas alteradas: a verificação de administradores da V9 roda em
 * {@code UPDATE OF papel}, e não deve disparar quando o usuário apenas troca de organização.
 */
@Entity
@DynamicUpdate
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

	/** Última vez que o usuário escolheu esta organização como ativa; nulo se nunca escolheu. */
	@Column(name = "selecionada_em")
	private Instant selectedAt;

	protected Membership() {
	}

	public Membership(UUID organizationId, UUID userId, Role role, Instant now) {
		this.id = UUID.randomUUID();
		this.organizationId = Objects.requireNonNull(organizationId);
		this.userId = Objects.requireNonNull(userId);
		this.role = Objects.requireNonNull(role);
		this.joinedAt = now.truncatedTo(ChronoUnit.MICROS);
	}

	/** Marca esta organização como a última usada: é a que fica ativa no próximo login. */
	public void select(Instant now) {
		this.selectedAt = now.truncatedTo(ChronoUnit.MICROS);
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

	public Instant getSelectedAt() {
		return selectedAt;
	}

}
