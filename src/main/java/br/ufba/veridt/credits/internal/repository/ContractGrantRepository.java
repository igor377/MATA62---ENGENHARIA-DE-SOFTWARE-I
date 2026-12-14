package br.ufba.veridt.credits.internal.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import br.ufba.veridt.credits.internal.dto.ContractGrantResponse;

/** Concessões de créditos por contrato (V20, {@code concessao_credito}): somente inserção, com RLS. */
@Repository
public class ContractGrantRepository {

	private static final String COLUMNS = "id, organizacao_id, quantidade, justificativa, usuario_id, criado_em";

	private final JdbcTemplate jdbc;

	public ContractGrantRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	public void insert(UUID id, UUID organizationId, UUID userId, int quantity, String justification,
			String idempotencyKey, Instant now) {
		jdbc.update("""
				INSERT INTO concessao_credito
					(id, organizacao_id, usuario_id, quantidade, justificativa, chave_idempotencia, criado_em)
				VALUES (?, ?, ?, ?, ?, ?, ?)""", id, organizationId, userId, quantity, justification, idempotencyKey,
				Timestamp.from(now));
	}

	/** A chave é única por usuário; o RLS só mostra a concessão se for da organização ativa. */
	public Optional<Grant> findByKey(UUID userId, String idempotencyKey) {
		return jdbc.query("SELECT " + COLUMNS + " FROM concessao_credito WHERE usuario_id = ? AND chave_idempotencia = ?",
				ContractGrantRepository::grant, userId, idempotencyKey).stream().findFirst();
	}

	public List<ContractGrantResponse> latest(UUID organizationId, int limit) {
		return jdbc.query("SELECT " + COLUMNS
				+ " FROM concessao_credito WHERE organizacao_id = ? ORDER BY criado_em DESC, id LIMIT ?",
				(rs, row) -> grant(rs, row).response(), organizationId, limit);
	}

	private static Grant grant(ResultSet rs, int row) throws SQLException {
		return new Grant(rs.getObject("organizacao_id", UUID.class),
				new ContractGrantResponse(rs.getObject("id", UUID.class), rs.getInt("quantidade"),
						rs.getString("justificativa"), rs.getObject("usuario_id", UUID.class),
						rs.getTimestamp("criado_em").toInstant()));
	}

	public record Grant(UUID organizationId, ContractGrantResponse response) {
	}

}
