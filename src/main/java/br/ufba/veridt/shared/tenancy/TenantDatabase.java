package br.ufba.veridt.shared.tenancy;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Define no banco, só até o fim da transação atual, a organização ou o usuário lidos pelo Row-Level Security (TEN-07).
 * A organização ativa já é definida no início de cada transação (TEN-01); isto serve para o código que age, de
 * propósito, em outra organização (a criação da organização pessoal, a troca de organização) ou pelo usuário antes de
 * haver organização (o login).
 */
@Component
public class TenantDatabase {

	/** Variável do PostgreSQL com o usuário, lida pela política de leitura de {@code membro_organizacao}. */
	public static final String USER_SETTING = "veridt.usuario_id";

	private final JdbcTemplate jdbc;

	public TenantDatabase(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	public void useOrganization(UUID organizationId) {
		set(OrganizationContext.DATABASE_SETTING, organizationId);
	}

	public void useUser(UUID userId) {
		set(USER_SETTING, userId);
	}

	private void set(String setting, UUID value) {
		// Fora de uma transação o valor valeria só para um comando, numa conexão qualquer do pool.
		if (!TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("Sem transação ativa");
		}
		jdbc.queryForObject("SELECT set_config(?, ?, true)", String.class, setting, value.toString());
	}

}
