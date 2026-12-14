package br.ufba.veridt.shared.audit;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import br.ufba.veridt.shared.tenancy.OrganizationContext;

/**
 * Só insere: a tabela {@code auditoria} recusa alterações e exclusões no próprio banco, e o trigger calcula
 * {@code seq}, {@code hash_anterior} e {@code hash} no fluxo da linha (V17) e move o IP e o user-agent para
 * {@code auditoria_origem}, deixando só o compromisso na cadeia.
 */
@Repository
public class AuditRepository {

	private static final String INSERT = """
			INSERT INTO auditoria (id, ocorrido_em, organizacao_id, papel, usuario_id, operacao, resultado, recurso_id,
				detalhe, ip_origem, agente_usuario, requisicao_id)
			VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS INET), ?, ?)
			""";

	private final JdbcTemplate jdbc;

	public AuditRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Grava com a organização do fluxo definida no banco e restaura a anterior. A linha é inserida no fim da
	 * transação, quando a organização definida pode ser outra (a troca de organização, a criação de um escritório):
	 * sem isso, o RLS recusaria a linha. Exige transação ativa, como o {@link AuditLog} garante.
	 */
	public void insert(Entry entry) {
		String previous = jdbc.queryForObject("SELECT current_setting(?, true)", String.class,
				OrganizationContext.DATABASE_SETTING);
		setOrganization(entry.organizationId() == null ? "" : entry.organizationId().toString());
		jdbc.update(INSERT, entry.id(), entry.occurredAt(), entry.organizationId(), entry.role(), entry.userId(),
				entry.operation(), entry.result().name(), entry.resourceId(), entry.detail(), entry.clientIp(),
				entry.userAgent(), entry.requestId());
		setOrganization(previous == null ? "" : previous);
	}

	private void setOrganization(String value) {
		jdbc.queryForObject("SELECT set_config(?, ?, true)", String.class, OrganizationContext.DATABASE_SETTING, value);
	}

	/**
	 * @param organizationId nulo no fluxo da instalação
	 * @param role papel de quem agiu na organização do fluxo, quando conhecido
	 */
	public record Entry(UUID id, OffsetDateTime occurredAt, UUID organizationId, String role, UUID userId,
			String operation, AuditResult result, UUID resourceId, String detail, String clientIp, String userAgent,
			UUID requestId) {
	}

}
