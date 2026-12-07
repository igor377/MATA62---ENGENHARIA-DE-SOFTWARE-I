package br.ufba.veridt.credits.internal.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Organização de cada pedido (V20, {@code pagamento_roteamento}). O webhook e a reconciliação chegam sem organização
 * ativa e o RLS esconde o pedido; esta tabela só tem IDs, então fica sem RLS (P16). Quem a lê confirma o pedido
 * dentro da organização encontrada.
 */
@Repository
public class PaymentRoutingRepository {

	private final JdbcTemplate jdbc;

	public PaymentRoutingRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** Na transação que grava o pedido. */
	public void insert(UUID purchaseId, UUID organizationId, Instant now) {
		jdbc.update("INSERT INTO pagamento_roteamento (pedido_id, organizacao_id, criado_em) VALUES (?, ?, ?)",
				purchaseId, organizationId, Timestamp.from(now));
	}

	public Optional<UUID> organizationOf(UUID purchaseId) {
		return jdbc.queryForList("SELECT organizacao_id FROM pagamento_roteamento WHERE pedido_id = ?", UUID.class,
				purchaseId)
			.stream()
			.findFirst();
	}

}
