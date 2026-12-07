package br.ufba.veridt.anchoring.internal.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Leitura das cadeias de auditoria (AUD-02) para a ANC-04. As cabeças ficam em {@code auditoria_cadeia}, sem RLS; as
 * linhas da {@code auditoria} passam pelo RLS, então a leitura de um elo precisa do contexto do fluxo.
 */
@Repository
public class AuditChainReader {

	private final JdbcTemplate jdbc;

	public AuditChainReader(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** Cabeça de cada fluxo; {@code organizationId} nulo é o fluxo da instalação. */
	public List<Head> heads() {
		return jdbc.query("SELECT organizacao_id, ultima_seq, ultimo_hash FROM auditoria_cadeia ORDER BY id",
				(rs, row) -> new Head(rs.getObject("organizacao_id", UUID.class), rs.getLong("ultima_seq"),
						rs.getString("ultimo_hash")));
	}

	/** Hash gravado no elo {@code seq} do fluxo, se a linha existir. */
	public Optional<String> hashAt(UUID organizationId, long seq) {
		return jdbc.queryForList("SELECT hash FROM auditoria WHERE organizacao_id IS NOT DISTINCT FROM CAST(? AS UUID) "
				+ "AND seq = ?", String.class, organizationId, seq).stream().findFirst();
	}

	public record Head(UUID organizationId, long seq, String hash) {
	}

}
