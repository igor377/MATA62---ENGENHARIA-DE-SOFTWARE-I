package br.ufba.veridt.identity;

import java.util.UUID;

/**
 * Sessões de um usuário. O {@code organization} as encerra quando o papel de um membro muda ou ele é removido
 * (ORG-06): o papel fica guardado na sessão e, sem isso, continuaria valendo até ela acabar.
 */
public interface UserSessions {

	/**
	 * Encerra todas as sessões do usuário depois do commit da transação atual; se ela for desfeita, nada é encerrado.
	 * Exige uma transação ativa.
	 */
	void endAllAfterCommit(UUID userId);

}
