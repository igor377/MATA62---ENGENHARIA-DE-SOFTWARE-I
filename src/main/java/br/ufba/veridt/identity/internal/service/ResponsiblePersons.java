package br.ufba.veridt.identity.internal.service;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.ufba.veridt.identity.internal.repository.UserRepository;
import br.ufba.veridt.shared.session.ResponsiblePerson;

/** Monta a cópia do responsável que vai para a sessão (P5). */
@Service
public class ResponsiblePersons {

	private final UserRepository users;

	public ResponsiblePersons(UserRepository users) {
		this.users = users;
	}

	@Transactional(readOnly = true)
	public Optional<ResponsiblePerson> forUser(UUID userId) {
		return users.findById(userId)
			.map(user -> new ResponsiblePerson(user.getFullName(), user.getCpf(), user.getEmail()));
	}

}
