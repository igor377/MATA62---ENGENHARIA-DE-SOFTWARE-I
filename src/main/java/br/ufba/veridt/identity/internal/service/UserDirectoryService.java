package br.ufba.veridt.identity.internal.service;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.ufba.veridt.identity.UserDirectory;
import br.ufba.veridt.identity.UserSummary;
import br.ufba.veridt.identity.internal.domain.User;
import br.ufba.veridt.identity.internal.repository.UserRepository;

@Service
class UserDirectoryService implements UserDirectory {

	private final UserRepository users;

	UserDirectoryService(UserRepository users) {
		this.users = users;
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<UserSummary> find(UUID userId) {
		return users.findById(userId).map(UserDirectoryService::summary);
	}

	@Override
	@Transactional(readOnly = true)
	public List<UserSummary> findAll(Collection<UUID> userIds) {
		return users.findAllById(userIds).stream().map(UserDirectoryService::summary).toList();
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<UUID> findIdByEmail(String email) {
		return users.findByEmail(User.normalizeEmail(email)).map(User::getId);
	}

	private static UserSummary summary(User user) {
		return new UserSummary(user.getId(), user.getFullName(), user.getEmail());
	}

}
