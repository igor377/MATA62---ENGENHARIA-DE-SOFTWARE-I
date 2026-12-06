package br.ufba.veridt.capture.internal.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Execução de uma captura (V18): o registro que ela alimenta, os blocos cobrados e as partes salvas. Pertence à
 * organização ativa no início (RLS); só o membro que iniciou a controla.
 */
@Entity
@Table(name = "sessao_captura")
public class CaptureSession {

	@Id
	private UUID id;

	@Column(name = "organizacao_id", nullable = false, updatable = false)
	private UUID organizationId;

	@Column(name = "usuario_id", nullable = false, updatable = false)
	private UUID userId;

	@Column(name = "registro_id", nullable = false, updatable = false)
	private UUID recordId;

	@Column(name = "chave_idempotencia", nullable = false, length = 100, updatable = false)
	private String idempotencyKey;

	@Enumerated(EnumType.STRING)
	@Column(name = "tipo", nullable = false, length = 10, updatable = false)
	private CaptureType type;

	@Enumerated(EnumType.STRING)
	@Column(name = "estado", nullable = false, length = 20)
	private CaptureState state;

	@Column(nullable = false, length = 2048, updatable = false)
	private String url;

	@Column(name = "partes", nullable = false)
	private int parts;

	@Column(name = "blocos_debitados", nullable = false)
	private int blocksDebited;

	@Column(name = "creditos_debitados", nullable = false)
	private int creditsDebited;

	@Column(name = "creditos_estornados", nullable = false)
	private int creditsRefunded;

	@Column(name = "motivo", length = 60)
	private String reason;

	@Column(name = "iniciada_em", nullable = false, updatable = false)
	private Instant startedAt;

	@Column(name = "atualizada_em", nullable = false)
	private Instant updatedAt;

	@Column(name = "finalizada_em")
	private Instant finishedAt;

	protected CaptureSession() {
	}

	public CaptureSession(UUID id, UUID organizationId, UUID userId, UUID recordId, String idempotencyKey,
			CaptureType type, String url, int firstBlockCredits, Instant now) {
		this.id = id;
		this.organizationId = organizationId;
		this.userId = userId;
		this.recordId = recordId;
		this.idempotencyKey = idempotencyKey;
		this.type = type;
		this.url = url;
		this.state = CaptureState.INICIANDO;
		this.blocksDebited = 1;
		this.creditsDebited = firstBlockCredits;
		this.startedAt = now.truncatedTo(ChronoUnit.MICROS);
		this.updatedAt = this.startedAt;
	}

	/**
	 * Muda de estado; um estado final grava a data de fim e o motivo.
	 *
	 * @throws IllegalStateException se a transição não existir na máquina de estados
	 */
	public void moveTo(CaptureState next, String reason, Instant now) {
		if (!state.canMoveTo(next)) {
			throw new IllegalStateException("Transição de captura inválida: " + state + " -> " + next);
		}
		this.state = next;
		this.updatedAt = now.truncatedTo(ChronoUnit.MICROS);
		if (next.isFinal()) {
			this.finishedAt = this.updatedAt;
			this.reason = reason;
		}
	}

	public void blockDebited(int credits, Instant now) {
		this.blocksDebited++;
		this.creditsDebited += credits;
		this.updatedAt = now.truncatedTo(ChronoUnit.MICROS);
	}

	public void partSaved(Instant now) {
		this.parts++;
		this.updatedAt = now.truncatedTo(ChronoUnit.MICROS);
	}

	public void refunded(int credits) {
		this.creditsRefunded += credits;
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

	public UUID getRecordId() {
		return recordId;
	}

	public CaptureType getType() {
		return type;
	}

	public CaptureState getState() {
		return state;
	}

	public String getUrl() {
		return url;
	}

	public int getParts() {
		return parts;
	}

	public int getBlocksDebited() {
		return blocksDebited;
	}

	public int getCreditsDebited() {
		return creditsDebited;
	}

	public int getCreditsRefunded() {
		return creditsRefunded;
	}

	public String getReason() {
		return reason;
	}

	public Instant getStartedAt() {
		return startedAt;
	}

	public Instant getFinishedAt() {
		return finishedAt;
	}

}
