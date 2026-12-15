package br.ufba.veridt.identity.internal.event;

import java.util.UUID;

/**
 * A senha do usuário foi redefinida ou trocada. Evento interno do módulo.
 *
 * @param keptSessionId sessão que continua aberta (a de quem trocou a senha logado); nulo encerra todas
 */
public record PasswordChanged(UUID userId, String keptSessionId) {

	public PasswordChanged(UUID userId) {
		this(userId, null);
	}

}
