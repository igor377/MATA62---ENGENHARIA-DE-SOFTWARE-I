package br.ufba.veridt.shared.tenancy;

import java.sql.PreparedStatement;
import java.sql.SQLException;

import org.hibernate.Session;
import org.springframework.orm.jpa.vendor.HibernateJpaDialect;
import org.springframework.transaction.TransactionDefinition;

import jakarta.persistence.EntityManager;

/**
 * Informa ao banco a organização ativa no início de cada transação (ADR-0004, TEN-01), como um {@code SET LOCAL}: o
 * valor vale só até o commit ou rollback e não fica na conexão devolvida ao pool.
 * <p>
 * Roda dentro do {@code doBegin} do {@code JpaTransactionManager}: se falhar, o próprio Spring desfaz a transação e
 * fecha o {@code EntityManager}. Sem organização ativa (sem login, tarefa agendada), a variável não é definida.
 * Transações {@code REQUIRES_NEW} passam por aqui também; transações aninhadas (savepoint) herdam o valor.
 */
public class OrganizationJpaDialect extends HibernateJpaDialect {

	private static final String SET_LOCAL = "SELECT set_config(?, ?, true)";

	@Override
	public Object beginTransaction(EntityManager entityManager, TransactionDefinition definition)
			throws SQLException {
		Object data = super.beginTransaction(entityManager, definition);
		OrganizationContext context = OrganizationContext.current();
		if (context != null) {
			entityManager.unwrap(Session.class).doWork(connection -> {
				try (PreparedStatement statement = connection.prepareStatement(SET_LOCAL)) {
					statement.setString(1, OrganizationContext.DATABASE_SETTING);
					statement.setString(2, context.organizationId().toString());
					statement.execute();
				}
			});
		}
		return data;
	}

}
