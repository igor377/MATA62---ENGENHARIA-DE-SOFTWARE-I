package br.ufba.veridt.records.internal.dto;

import java.time.Instant;

import br.ufba.veridt.records.RecordFileKind;

public record RecordFileResponse(int position, String name, RecordFileKind kind, long sizeBytes, String sha256,
		String pageUrl, Instant capturedAt) {
}
