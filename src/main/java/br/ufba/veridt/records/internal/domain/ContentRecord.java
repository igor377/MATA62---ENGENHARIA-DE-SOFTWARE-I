package br.ufba.veridt.records.internal.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import br.ufba.veridt.records.RecordClosedException;
import br.ufba.veridt.records.RecordStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Registro de conteúdo (Apêndice A). Chama-se {@code ContentRecord} para não colidir com {@code java.lang.Record}.
 * O banco só aceita uma mudança: de {@code EM_ANDAMENTO} para um estado final, com a data de fim.
 */
@Entity
@Table(name = "registro")
public class ContentRecord {

	@Id
	private UUID id;

	@Generated
	@Column(name = "numero", insertable = false, updatable = false)
	private Long number;

	/**
	 * Dona do registro (TEN-04). Nula só nos registros anteriores à V12 de usuários sem organização pessoal; anulável
	 * no banco por compatibilidade com a versão anterior (ADR-0006).
	 */
	@Column(name = "organizacao_id", updatable = false)
	private UUID organizationId;

	/** Membro que fez o registro. */
	@Column(name = "usuario_id", nullable = false, updatable = false)
	private UUID userId;

	@Column(name = "titulo", nullable = false, length = 150, updatable = false)
	private String title;

	@Column(nullable = false, length = 2048, updatable = false)
	private String url;

	@Column(name = "responsavel_nome", nullable = false, length = 150, updatable = false)
	private String responsibleName;

	/** CPF do responsável no momento da captura (P5, V18); nulo nos registros anteriores. Não sai na API. */
	@Column(name = "responsavel_cpf", length = 11, updatable = false)
	@JdbcTypeCode(SqlTypes.CHAR)
	private String responsibleCpf;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private RecordStatus status;

	@Column(name = "iniciado_em", nullable = false, updatable = false)
	private Instant startedAt;

	@Column(name = "finalizado_em")
	private Instant finishedAt;

	protected ContentRecord() {
	}

	public ContentRecord(UUID organizationId, UUID userId, String title, String url, String responsibleName,
			String responsibleCpf, Instant startedAt) {
		this.id = UUID.randomUUID();
		this.organizationId = organizationId;
		this.userId = userId;
		this.title = title.strip();
		this.url = url.strip();
		this.responsibleName = responsibleName.strip();
		this.responsibleCpf = responsibleCpf;
		this.status = RecordStatus.EM_ANDAMENTO;
		this.startedAt = startedAt.truncatedTo(ChronoUnit.MICROS);
	}

	/**
	 * Leva o registro ao estado final pedido. Devolve {@code false} se ele já estava nesse estado (nada muda).
	 *
	 * @throws RecordClosedException se ele já estava no outro estado final
	 */
	public boolean finish(RecordStatus target, Instant now) {
		if (status == target) {
			return false;
		}
		if (status != RecordStatus.EM_ANDAMENTO) {
			throw new RecordClosedException();
		}
		status = target;
		finishedAt = now.truncatedTo(ChronoUnit.MICROS);
		return true;
	}

	public boolean isInProgress() {
		return status == RecordStatus.EM_ANDAMENTO;
	}

	public UUID getId() {
		return id;
	}

	public long getNumber() {
		return number;
	}

	public UUID getOrganizationId() {
		return organizationId;
	}

	public UUID getUserId() {
		return userId;
	}

	public String getTitle() {
		return title;
	}

	public String getUrl() {
		return url;
	}

	public String getResponsibleName() {
		return responsibleName;
	}

	/** CPF do responsável (P5): só para o relatório em PDF, nunca em JSON nem em log. */
	public String getResponsibleCpf() {
		return responsibleCpf;
	}

	public RecordStatus getStatus() {
		return status;
	}

	public Instant getStartedAt() {
		return startedAt;
	}

	public Instant getFinishedAt() {
		return finishedAt;
	}

}
