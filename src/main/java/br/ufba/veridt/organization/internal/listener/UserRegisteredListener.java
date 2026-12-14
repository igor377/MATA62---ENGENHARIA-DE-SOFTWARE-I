package br.ufba.veridt.organization.internal.listener;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import br.ufba.veridt.identity.UserRegistered;
import br.ufba.veridt.organization.internal.service.PersonalOrganizationService;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import br.ufba.veridt.shared.tenancy.TenancyProperties;

/**
 * Cria a organização pessoal no cadastro. Síncrono, na transação do cadastro: o usuário nunca existe sem organização,
 * e uma falha aqui desfaz o cadastro. A instalação dedicada tem uma única organização e não cria a pessoal (TEN-09).
 */
@Component
@EnableConfigurationProperties(TenancyProperties.class)
class UserRegisteredListener {

	private final PersonalOrganizationService personalOrganizations;
	private final TenancyProperties tenancy;

	UserRegisteredListener(PersonalOrganizationService personalOrganizations, TenancyProperties tenancy) {
		this.personalOrganizations = personalOrganizations;
		this.tenancy = tenancy;
	}

	@EventListener
	void on(UserRegistered event) {
		if (!tenancy.dedicated()) {
			personalOrganizations.createFor(event.userId());
		}
	}

}
