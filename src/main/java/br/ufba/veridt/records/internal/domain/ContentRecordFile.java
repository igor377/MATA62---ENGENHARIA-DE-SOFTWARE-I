package br.ufba.veridt.records.internal.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import br.ufba.veridt.records.RecordFileKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Arquivo de um registro. Somente de inserção: o banco recusa alterar ou apagar, então o hash não muda. */
@Entity
@Immutable
@Table(name = "arquivo_registro")
public class ContentRecordFile {

	@Id
	private UUID id;

	@Column(name = "registro_id", nullable = false)
	private UUID recordId;

	@Column(name = "ordem", nullable = false)
	private int position;

	@Enumerated(EnumType.STRING)
	@Column(name = "tipo", nullable = false, length = 10)
	private RecordFileKind kind;

	@Column(name = "nome", nullable = false, length = 100)
	private String name;

	@Column(name = "chave_armazenamento", nullable = false, length = 255)
	private String storageKey;

	@Column(name = "tipo_conteudo", nullable = false, length = 100)
	private String contentType;

	@Column(name = "tamanho_bytes", nullable = false)
	private long sizeBytes;

	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(nullable = false, length = 64)
	private String sha256;

	@Column(name = "url_pagina", nullable = false, length = 2048)
	private String pageUrl;

	@Column(name = "capturado_em", nullable = false)
	private Instant capturedAt;

	protected ContentRecordFile() {
	}

	public ContentRecordFile(UUID recordId, int position, RecordFileKind kind, String name, String storageKey,
			String contentType, long sizeBytes, String sha256, String pageUrl, Instant capturedAt) {
		this.id = UUID.randomUUID();
		this.recordId = recordId;
		this.position = position;
		this.kind = kind;
		this.name = name;
		this.storageKey = storageKey;
		this.contentType = contentType;
		this.sizeBytes = sizeBytes;
		this.sha256 = sha256;
		this.pageUrl = pageUrl;
		this.capturedAt = capturedAt.truncatedTo(ChronoUnit.MICROS);
	}

	public UUID getId() {
		return id;
	}

	public UUID getRecordId() {
		return recordId;
	}

	public int getPosition() {
		return position;
	}

	public RecordFileKind getKind() {
		return kind;
	}

	public String getName() {
		return name;
	}

	public String getStorageKey() {
		return storageKey;
	}

	public String getContentType() {
		return contentType;
	}

	public long getSizeBytes() {
		return sizeBytes;
	}

	public String getSha256() {
		return sha256;
	}

	public String getPageUrl() {
		return pageUrl;
	}

	public Instant getCapturedAt() {
		return capturedAt;
	}

}
