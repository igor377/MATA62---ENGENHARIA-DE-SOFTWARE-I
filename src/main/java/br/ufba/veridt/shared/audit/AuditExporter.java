package br.ufba.veridt.shared.audit;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import br.ufba.veridt.shared.tenancy.OrganizationContext;
import tools.jackson.databind.json.JsonMapper;

/**
 * Exporta o fluxo de uma organização (AUD-02) em NDJSON, uma linha por evento, na ordem da cadeia. Sai só o que a
 * organização enxerga pelo RLS, sem dados de outras, e sem IP nem user-agent (AUD-03): o compromisso da origem basta
 * para recalcular cada hash no formato 2.
 */
@Component
public class AuditExporter {

	private final JdbcTemplate jdbc;
	private final JsonMapper json;
	private final TransactionTemplate snapshot;

	public AuditExporter(JdbcTemplate jdbc, JsonMapper json, PlatformTransactionManager transactionManager) {
		this.jdbc = jdbc;
		this.json = json;
		this.snapshot = new TransactionTemplate(transactionManager);
		this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
		this.snapshot.setReadOnly(true);
	}

	public void export(UUID organizationId, OutputStream out) {
		AuditStream stream = AuditStream.organization(organizationId);
		OrganizationContext.callAs(stream.readContext(), () -> snapshot.execute(status -> {
			jdbc.query("""
					SELECT seq, id, ocorrido_em, organizacao_id, papel, usuario_id, operacao, resultado, recurso_id,
						detalhe, origem_compromisso, requisicao_id, versao_formato, hash_anterior, hash
					FROM auditoria WHERE organizacao_id = ? ORDER BY seq
					""", rs -> {
				Map<String, Object> line = new LinkedHashMap<>();
				line.put("seq", rs.getLong("seq"));
				line.put("id", rs.getObject("id", UUID.class));
				line.put("ocorridoEm", rs.getObject("ocorrido_em", OffsetDateTime.class)
					.withOffsetSameInstant(ZoneOffset.UTC)
					.toString());
				line.put("organizacaoId", rs.getObject("organizacao_id", UUID.class));
				line.put("papel", rs.getString("papel"));
				line.put("usuarioId", rs.getObject("usuario_id", UUID.class));
				line.put("operacao", rs.getString("operacao"));
				line.put("resultado", rs.getString("resultado"));
				line.put("recursoId", rs.getObject("recurso_id", UUID.class));
				line.put("detalhe", rs.getString("detalhe"));
				line.put("origemCompromisso", rs.getString("origem_compromisso"));
				line.put("requisicaoId", rs.getObject("requisicao_id", UUID.class));
				line.put("versaoFormato", rs.getObject("versao_formato"));
				line.put("hashAnterior", rs.getString("hash_anterior"));
				line.put("hash", rs.getString("hash"));
				try {
					out.write(json.writeValueAsBytes(line));
					out.write('\n');
				}
				catch (IOException ex) {
					throw new UncheckedIOException(ex);
				}
			}, organizationId);
			return null;
		}));
	}

}
