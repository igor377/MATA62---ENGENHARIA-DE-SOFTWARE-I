package br.ufba.veridt.records.internal.dto;

import java.time.Instant;
import java.util.UUID;

import br.ufba.veridt.records.RecordStatus;

/** Linha da listagem (Apêndice A: título, início, fim e status; os detalhes ficam na rota do registro). */
public record RecordSummaryResponse(UUID id, long number, String title, String url, RecordStatus status,
		Instant startedAt, Instant finishedAt) {
}
