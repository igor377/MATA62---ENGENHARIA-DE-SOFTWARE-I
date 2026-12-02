package br.ufba.veridt.records.internal.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import br.ufba.veridt.records.RecordFileKind;
import br.ufba.veridt.records.RecordStatus;

/** {@code manifesto.json} do ZIP. Não traz o nome do responsável nem outro dado pessoal. */
public record ExportManifest(long number, UUID id, String title, String url, RecordStatus status, Instant startedAt,
		Instant finishedAt, List<File> files) {

	public record File(int position, String name, RecordFileKind kind, long sizeBytes, String sha256, String pageUrl,
			Instant capturedAt) {
	}

}
