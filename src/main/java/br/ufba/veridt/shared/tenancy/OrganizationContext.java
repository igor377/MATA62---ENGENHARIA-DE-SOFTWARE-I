package br.ufba.veridt.shared.tenancy;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Organização ativa da sessão e o papel do usuário nela (ADR-0003). Fica guardada na sessão (Spring Session JDBC,
 * serializada: renomear a classe ou os campos invalida as sessões abertas) e, durante cada requisição, num thread-local
 * lido pelos módulos sem dependerem de {@code organization}.
 */
public record OrganizationContext(UUID organizationId, Role role) implements Serializable {

	/** Atributo da sessão HTTP que guarda a organização ativa. */
	public static final String SESSION_ATTRIBUTE = "veridt.organizacaoAtiva";

	/**
	 * Variável do PostgreSQL com a organização ativa, definida com escopo de transação (TEN-01) e lida pelo Row-Level
	 * Security (TEN-07). Fora de uma transação com organização, {@code current_setting(..., true)} devolve nulo ou
	 * vazio: as políticas devem usar {@code NULLIF(current_setting('veridt.organizacao_id', true), '')::uuid}.
	 */
	public static final String DATABASE_SETTING = "veridt.organizacao_id";

	private static final ThreadLocal<OrganizationContext> CURRENT = new ThreadLocal<>();

	public OrganizationContext {
		Objects.requireNonNull(organizationId);
		Objects.requireNonNull(role);
	}

	/** Organização ativa da requisição atual, ou nulo quando não há (sem login ou fora de uma requisição). */
	public static OrganizationContext current() {
		return CURRENT.get();
	}

	/**
	 * Organização ativa de uma rota que exige permissão. O {@code PermissionInterceptor} já responde 403 sem
	 * organização, então a ausência aqui é erro de programação.
	 */
	public static OrganizationContext require() {
		OrganizationContext context = CURRENT.get();
		if (context == null) {
			throw new IllegalStateException("Sem organização ativa");
		}
		return context;
	}

	/** Usado só pelo filtro que monta o contexto da requisição. */
	public static void set(OrganizationContext context) {
		if (context == null) {
			CURRENT.remove();
		}
		else {
			CURRENT.set(context);
		}
	}

	public static void clear() {
		CURRENT.remove();
	}

	/**
	 * Executa na organização indicada (ou sem nenhuma, se nula) e restaura a anterior ao fim, mesmo com exceção. É como
	 * uma tarefa agendada define a organização explicitamente.
	 */
	public static void runAs(OrganizationContext context, Runnable task) {
		callAs(context, () -> {
			task.run();
			return null;
		});
	}

	public static <T> T callAs(OrganizationContext context, Supplier<T> task) {
		OrganizationContext previous = CURRENT.get();
		set(context);
		try {
			return task.get();
		}
		finally {
			set(previous);
		}
	}

}
