package br.ufba.veridt.shared.tenancy;

import org.springframework.core.task.TaskDecorator;

/**
 * Leva a organização ativa para outras threads (ADR-0004: a organização acompanha toda transação, inclusive em
 * trabalho assíncrono). O valor anterior da thread é restaurado ao fim, para que threads reaproveitadas do pool não
 * levem a organização de uma tarefa para a próxima.
 */
public class OrganizationContextTaskDecorator implements TaskDecorator {

	public enum Mode {

		/** {@code @Async}: herda a organização da thread que submeteu a tarefa (a da requisição). */
		INHERIT,

		/**
		 * Tarefa agendada: começa sempre sem organização. Quem precisar de uma a define explicitamente com
		 * {@link OrganizationContext#runAs}.
		 */
		NONE

	}

	private final Mode mode;

	public OrganizationContextTaskDecorator(Mode mode) {
		this.mode = mode;
	}

	@Override
	public Runnable decorate(Runnable runnable) {
		// Capturado aqui, na thread que submete: dentro do run() já seria a thread do pool.
		OrganizationContext captured = mode == Mode.INHERIT ? OrganizationContext.current() : null;
		return () -> OrganizationContext.runAs(captured, runnable);
	}

}
