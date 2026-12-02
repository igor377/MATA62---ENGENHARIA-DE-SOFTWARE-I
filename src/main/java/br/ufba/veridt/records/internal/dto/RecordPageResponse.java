package br.ufba.veridt.records.internal.dto;

import java.util.List;

/** Página no formato que o frontend espera; {@code page} começa em 0. */
public record RecordPageResponse(List<RecordSummaryResponse> content, int page, int size, long totalElements,
		int totalPages) {
}
