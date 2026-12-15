package br.ufba.veridt.identity.internal.listener;

import java.util.Map;
import java.util.UUID;

import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import br.ufba.veridt.identity.internal.event.AccessRevoked;
import br.ufba.veridt.identity.internal.event.PasswordChanged;
import br.ufba.veridt.identity.internal.event.ProfileChanged;
import br.ufba.veridt.shared.session.ResponsiblePerson;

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

	/** Na troca de senha com a sessão aberta, só a sessão de quem trocou continua. */
	@TransactionalEventListener
	void on(PasswordChanged event) {
		sessions.findByPrincipalName(event.userId().toString())
			.keySet()
			.stream()
			.filter(id -> !id.equals(event.keptSessionId()))
			.forEach(sessions::deleteById);
	}

	@TransactionalEventListener
	void on(AccessRevoked event) {
		sessions.findByPrincipalName(event.userId().toString()).keySet().forEach(sessions::deleteById);
	}

	/**
	 * As outras sessões perdem a cópia do responsável (P5), que o {@code ActiveOrganizationFilter} refaz com o nome novo
	 * no acesso seguinte. A sessão de quem alterou recebe a cópia nova na própria requisição.
	 */
	@TransactionalEventListener
	void on(ProfileChanged event) {
		dropResponsiblePerson(sessions, event);
	}

	private static <S extends Session> void dropResponsiblePerson(FindByIndexNameSessionRepository<S> sessions,
			ProfileChanged event) {
		Map<String, S> open = sessions.findByPrincipalName(event.userId().toString());
		open.forEach((id, session) -> {
			if (!id.equals(event.currentSessionId())) {
				session.removeAttribute(ResponsiblePerson.SESSION_ATTRIBUTE);
				sessions.save(session);
			}
		});
	}

}
