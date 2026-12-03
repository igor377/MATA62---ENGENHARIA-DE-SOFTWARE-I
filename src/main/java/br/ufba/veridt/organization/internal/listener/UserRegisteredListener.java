package br.ufba.veridt.organization.internal.listener;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import br.ufba.veridt.identity.UserRegistered;
import br.ufba.veridt.organization.internal.service.PersonalOrganizationService;

/**
 * Cria a organização pessoal no cadastro. Síncrono, na transação do cadastro: o usuário nunca existe sem organização,
 * e uma falha aqui desfaz o cadastro.
 */
@Component
class UserRegisteredListener {

	private final PersonalOrganizationService personalOrganizations;

	UserRegisteredListener(PersonalOrganizationService personalOrganizations) {
		this.personalOrganizations = personalOrganizations;
	}

	@EventListener
	void on(UserRegistered event) {
		personalOrganizations.createFor(event.userId());
	}

}
