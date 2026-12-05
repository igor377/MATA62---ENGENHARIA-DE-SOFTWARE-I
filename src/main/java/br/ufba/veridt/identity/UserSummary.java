package br.ufba.veridt.identity;

import java.util.UUID;

/**
 * Nome e e-mail de uma conta, para outros módulos (a lista de membros de uma organização, o aceite de um convite). O
 * e-mail é dado pessoal: pode ir para a resposta de quem tem direito a vê-lo, nunca para logs.
 */
public record UserSummary(UUID id, String fullName, String email) {

	/** Sem nome nem e-mail: records aparecem em logs e mensagens de erro. */
	@Override
	public String toString() {
		return "UserSummary[id=" + id + "]";
	}

}
