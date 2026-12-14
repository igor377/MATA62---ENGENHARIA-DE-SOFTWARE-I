package br.ufba.veridt.identity.internal.service;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.ufba.veridt.identity.AdministratorProvisioning;
import br.ufba.veridt.identity.internal.audit.IdentityAuditOperation;
import br.ufba.veridt.identity.internal.domain.User;
import br.ufba.veridt.identity.internal.domain.UserType;
import br.ufba.veridt.identity.internal.exception.CpfAlreadyRegisteredException;
import br.ufba.veridt.identity.internal.repository.UserRepository;
import br.ufba.veridt.shared.audit.AuditLog;

@Service
class AdministratorProvisioningService implements AdministratorProvisioning {

	private final UserRepository users;
	private final PasswordEncoder passwordEncoder;
	private final PasswordResetService passwordReset;
	private final AuditLog auditLog;

	AdministratorProvisioningService(UserRepository users, PasswordEncoder passwordEncoder,
			PasswordResetService passwordReset, AuditLog auditLog) {
		this.users = users;
		this.passwordEncoder = passwordEncoder;
		this.passwordReset = passwordReset;
		this.auditLog = auditLog;
	}

	@Override
	@Transactional
	public UUID provision(String fullName, String email, String cpf) {
		Optional<User> existing = users.findByEmail(User.normalizeEmail(email));
		if (existing.isPresent()) {
			return existing.get().getId();
		}
		if (users.existsByCpf(User.normalizeCpf(cpf))) {
			throw new CpfAlreadyRegisteredException();
		}
		// Ninguém conhece esta senha: o administrador define a sua pelo link de redefinição.
		User user = new User(fullName, email, passwordEncoder.encode(SecureTokens.newToken()), cpf, UserType.COMUM);
		// O e-mail foi informado pelo operador da instalação, e o link para definir a senha vai para ele.
		user.confirmEmail(Instant.now());
		users.saveAndFlush(user);
		passwordReset.issueToken(user);
		auditLog.recordSuccess(IdentityAuditOperation.ADMINISTRADOR_PROVISIONADO, user.getId());
		return user.getId();
	}

}
