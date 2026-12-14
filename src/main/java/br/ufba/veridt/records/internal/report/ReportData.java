package br.ufba.veridt.records.internal.report;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** O que vai no relatório. Contém o CPF: nunca em log, {@code toString} nem resposta JSON. */
public record ReportData(UUID reportId, UUID recordId, long recordNumber, String title, String url, String status,
		String responsibleName, String responsibleCpf, Instant startedAt, Instant finishedAt, int imageCount,
		int videoCount, List<File> files, String manifestSha256, Instant timestampedAt, String timestampAuthority,
		Instant anchoredAt, String installation, String softwareVersion) {

	public record File(int position, String name, String kind, long sizeBytes, String sha256, String pageUrl,
			Instant capturedAt) {
	}

	@Override
	public String toString() {
		return "ReportData[reportId=" + reportId + ", recordId=" + recordId + "]";
	}

}
