package br.ufba.veridt.shared.tenancy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Tarefas do sistema que passam por todas as organizações (P16, TEN-08), sem {@code BYPASSRLS}: cada organização roda
 * numa transação própria, com ela definida no banco como em qualquer requisição. É o caminho para as tarefas agendadas
 * que leem dados de organização (CRE-06, ANC-04); as que só usam tabelas sem RLS não precisam dele.
 */
@Component
public class OrganizationTasks {

	private static final Logger log = LoggerFactory.getLogger(OrganizationTasks.class);

	private final JdbcTemplate jdbc;
	private final TransactionTemplate transaction;

	public OrganizationTasks(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
		this.jdbc = jdbc;
		this.transaction = new TransactionTemplate(transactionManager);
	}

	/**
	 * Executa a tarefa em cada organização, como administrador dela (tarefa do sistema). A falha numa organização
	 * desfaz só a transação dela e não interrompe as outras.
	 *
	 * @return as organizações em que a tarefa falhou
	 */
	public List<UUID> forEachOrganization(Consumer<UUID> task) {
		// A tabela de organizações não tem RLS: é o cadastro, sem dados delas.
		List<UUID> organizations = jdbc.queryForList("SELECT id FROM organizacao ORDER BY criado_em, id", UUID.class);
		List<UUID> failed = new ArrayList<>();
		for (UUID organizationId : organizations) {
			try {
				OrganizationContext.runAs(new OrganizationContext(organizationId, Role.ADMINISTRADOR),
						() -> transaction.executeWithoutResult(status -> task.accept(organizationId)));
			}
			catch (RuntimeException ex) {
				log.warn("Tarefa falhou na organização {}", organizationId, ex);
				failed.add(organizationId);
			}
		}
		return failed;
	}

}
