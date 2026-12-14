package br.ufba.veridt.records.internal.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import br.ufba.veridt.records.RecordFileKind;
import br.ufba.veridt.records.RecordStatus;

/**
 * Detalhes do registro (Apêndice A): id, título, início, fim, tipos de dados registrados, número de imagens e vídeos e
 * usuário responsável, mais os arquivos com o hash de cada um. {@code anchoring} é {@code PENDENTE} ou {@code ANCORADA}
 * (ADR-0005), ou nulo para registro sem ancoragem (em andamento, sem arquivos ou anterior à Fase 6).
 */
public record RecordDetailsResponse(UUID id, long number, String title, String url, RecordStatus status,
		Instant startedAt, Instant finishedAt, String responsible, List<RecordFileKind> dataTypes, int imageCount,
		int videoCount, List<RecordFileResponse> files, String anchoring, Instant anchoredAt) {
}
