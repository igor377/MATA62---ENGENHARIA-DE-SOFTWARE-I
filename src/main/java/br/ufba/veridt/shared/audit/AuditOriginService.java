package br.ufba.veridt.shared.audit;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import br.ufba.veridt.shared.tenancy.OrganizationContext;

/**
 * Origem do acesso fora da cadeia (AUD-03, P10). O IP e o user-agent de cada evento ficam em {@code auditoria_origem},
 * com um sal aleatório; a cadeia guarda só {@code SHA-256(sal || origem)}. Apagar a origem vencida não quebra a cadeia,
 * e dentro do prazo ela pode ser conferida contra o compromisso.
 * <p>
 * IP e user-agent são dados pessoais: nunca vão para logs nem para respostas da API. Por isso não há rota.
 */
@Component
public class AuditOriginService {

	/** Resultado da conferência da origem de um evento. */
	public enum OriginCheck {
		/** A origem guardada bate com o compromisso da cadeia. */
		CONFERE,
		/** A origem foi alterada depois de gravada. */
		DIVERGE,
		/** O evento não tem origem, ela já foi apagada pela retenção ou não é visível. */
		AUSENTE
	}

	private final JdbcTemplate jdbc;
	private final TransactionTemplate transaction;

	public AuditOriginService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
		this.jdbc = jdbc;
		this.transaction = new TransactionTemplate(transactionManager);
	}

	/** Confere a origem do evento do fluxo dado contra o compromisso gravado na cadeia. */
	public OriginCheck check(AuditStream stream, UUID auditId) {
		List<Map<String, Object>> rows = OrganizationContext.callAs(stream.readContext(),
				() -> transaction.execute(status -> jdbc.queryForList("""
						SELECT o.sal, host(o.ip_origem) AS ip, o.agente_usuario, a.origem_compromisso
						FROM auditoria_origem o JOIN auditoria a ON a.id = o.auditoria_id
						WHERE o.auditoria_id = ?
						""", auditId)));
		if (rows.isEmpty()) {
			return OriginCheck.AUSENTE;
		}
		Map<String, Object> row = rows.getFirst();
		String commitment = commitment((byte[]) row.get("sal"), (String) row.get("ip"),
				(String) row.get("agente_usuario"));
		return commitment.equals(row.get("origem_compromisso")) ? OriginCheck.CONFERE : OriginCheck.DIVERGE;
	}

	/**
	 * Apaga as origens anteriores ao limite no fluxo dado, com ele definido no banco (RLS).
	 *
	 * @return quantas foram apagadas
	 */
	public int deleteBefore(AuditStream stream, Instant limit) {
		Integer deleted = OrganizationContext.callAs(stream.readContext(),
				() -> transaction.execute(status -> jdbc.update(
						"DELETE FROM auditoria_origem WHERE organizacao_id IS NOT DISTINCT FROM CAST(? AS UUID) "
								+ "AND ocorrido_em < ?",
						stream.organizationId(), OffsetDateTime.ofInstant(limit, ZoneOffset.UTC))));
		return deleted == null ? 0 : deleted;
	}

	/** {@code SHA-256(sal || "<tam>:<ip>;<tam>:<agente>;")}, como {@code auditoria_compromisso_origem} da V17. */
	static String commitment(byte[] salt, String ip, String userAgent) {
		StringBuilder origin = new StringBuilder();
		AuditChainVerifier.field(origin, ip);
		AuditChainVerifier.field(origin, userAgent);
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		bytes.writeBytes(salt);
		bytes.writeBytes(origin.toString().getBytes(StandardCharsets.UTF_8));
		return AuditChainVerifier.sha256(bytes.toByteArray());
	}

}
