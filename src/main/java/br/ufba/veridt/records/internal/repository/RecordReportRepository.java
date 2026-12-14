package br.ufba.veridt.records.internal.repository;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Tabela {@code relatorio_registro} (V19): só inserção, sob o RLS da organização do registro. */
@Repository
public class RecordReportRepository {

	private final JdbcTemplate jdbc;

	public RecordReportRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	public Optional<StoredReport> findByRecord(UUID recordId) {
		return jdbc.query("""
				SELECT id, registro_id, chave_armazenamento, sha256, tamanho_bytes, gerado_em
				FROM relatorio_registro WHERE registro_id = ?""",
				(rs, row) -> new StoredReport(rs.getObject("id", UUID.class), rs.getObject("registro_id", UUID.class),
						rs.getString("chave_armazenamento"), rs.getString("sha256"), rs.getLong("tamanho_bytes"),
						rs.getTimestamp("gerado_em").toInstant()),
				recordId)
			.stream()
			.findFirst();
	}

	/** Outro relatório já gravado para o registro fica como está. */
	public boolean insertIfAbsent(StoredReport report, UUID organizationId) {
		return jdbc.update("""
				INSERT INTO relatorio_registro (id, registro_id, organizacao_id, chave_armazenamento, sha256,
					tamanho_bytes, gerado_em)
				VALUES (?, ?, ?, ?, ?, ?, ?)
				ON CONFLICT (registro_id) DO NOTHING""", report.id(), report.recordId(), organizationId,
				report.storageKey(), report.sha256(), report.sizeBytes(),
				report.generatedAt().atOffset(ZoneOffset.UTC)) == 1;
	}

	public record StoredReport(UUID id, UUID recordId, String storageKey, String sha256, long sizeBytes,
			Instant generatedAt) {
	}

}
