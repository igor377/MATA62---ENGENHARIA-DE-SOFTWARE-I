package br.ufba.veridt.identity.internal.listener;

import java.util.UUID;

import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import br.ufba.veridt.identity.internal.event.AccessRevoked;
import br.ufba.veridt.identity.internal.event.PasswordChanged;

/**
 * Encerra as sessões do usuário só depois do commit, quando a senha é redefinida ou o acesso dele numa organização
 * muda (ORG-06). O Spring Session usa transação própria: apagar antes deixaria uma janela em que um login criaria uma
 * sessão com a senha ou o papel antigos, que sobreviveria à mudança.
 */
@Component
class SessionTerminationListener {

	private final FindByIndexNameSessionRepository<? extends Session> sessions;

	SessionTerminationListener(FindByIndexNameSessionRepository<? extends Session> sessions) {
		this.sessions = sessions;
	}

	@TransactionalEventListener
	void on(PasswordChanged event) {
		endAll(event.userId());
	}

	@TransactionalEventListener
	void on(AccessRevoked event) {
		endAll(event.userId());
	}

	private void endAll(UUID userId) {
		sessions.findByPrincipalName(userId.toString()).keySet().forEach(sessions::deleteById);
	}

}
