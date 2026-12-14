package br.ufba.veridt.identity.internal.service;

import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import br.ufba.veridt.identity.UserSessions;
import br.ufba.veridt.identity.internal.event.AccessRevoked;

@Service
class UserSessionsService implements UserSessions {

	private final ApplicationEventPublisher events;

	UserSessionsService(ApplicationEventPublisher events) {
		this.events = events;
	}

	@Override
	public void endAllAfterCommit(UUID userId) {
		// Sem transação o evento seria descartado em silêncio e as sessões continuariam valendo.
		if (!TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("Sem transação ativa");
		}
		events.publishEvent(new AccessRevoked(userId));
	}

}
