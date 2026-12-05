package br.ufba.veridt.identity.internal.service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import br.ufba.veridt.identity.InvitationRedeemer;
import br.ufba.veridt.identity.UserRegistered;
import br.ufba.veridt.identity.internal.audit.IdentityAuditOperation;
import br.ufba.veridt.identity.internal.domain.OabRegistration;
import br.ufba.veridt.identity.internal.domain.User;
import br.ufba.veridt.identity.internal.dto.OabRegistrationRequest;
import br.ufba.veridt.identity.internal.dto.RegisterByInvitationRequest;
import br.ufba.veridt.identity.internal.dto.RegisterUserRequest;
import br.ufba.veridt.identity.internal.dto.UserResponse;
import br.ufba.veridt.identity.internal.exception.CpfAlreadyRegisteredException;
import br.ufba.veridt.identity.internal.exception.EmailAlreadyRegisteredException;
import br.ufba.veridt.identity.internal.exception.OabAlreadyRegisteredException;
import br.ufba.veridt.identity.internal.exception.RegistrationConstraintTranslator;
import br.ufba.veridt.identity.internal.mapper.UserMapper;
import br.ufba.veridt.identity.internal.repository.OabRegistrationRepository;
import br.ufba.veridt.identity.internal.repository.UserRepository;
import br.ufba.veridt.shared.audit.AuditLog;
import jakarta.validation.Valid;
import br.ufba.veridt.identity.internal.exception.RegistrationByInvitationOnlyException;
import br.ufba.veridt.shared.tenancy.TenancyProperties;

/**
 * Cadastro de usuários (REQ 01). A senha é gravada só como hash Argon2id. A conta nasce sem o e-mail confirmado: o
 * login só é liberado depois do link enviado por e-mail (ID-08).
 */
@Service
@Validated
public class RegistrationService {

	private final UserRepository users;
	private final OabRegistrationRepository oabRegistrations;
	private final UserMapper mapper;
	private final PasswordEncoder passwordEncoder;
	private final RegistrationConstraintTranslator constraintTranslator;
	private final EmailConfirmationService emailConfirmation;
	private final ApplicationEventPublisher events;
	private final AuditLog auditLog;
	private final TenancyProperties tenancy;
	private final ObjectProvider<InvitationRedeemer> invitations;

	public RegistrationService(UserRepository users, OabRegistrationRepository oabRegistrations, UserMapper mapper,
			PasswordEncoder passwordEncoder, RegistrationConstraintTranslator constraintTranslator,
			EmailConfirmationService emailConfirmation, ApplicationEventPublisher events, AuditLog auditLog,
			TenancyProperties tenancy, ObjectProvider<InvitationRedeemer> invitations) {
		this.users = users;
		this.oabRegistrations = oabRegistrations;
		this.mapper = mapper;
		this.passwordEncoder = passwordEncoder;
		this.constraintTranslator = constraintTranslator;
		this.emailConfirmation = emailConfirmation;
		this.events = events;
		this.auditLog = auditLog;
		this.tenancy = tenancy;
		this.invitations = invitations;
	}

	@Transactional
	public UserResponse register(@Valid RegisterUserRequest request) {
		// P21: na instalação dedicada a conta nasce de um convite (ORG-05), não do cadastro aberto.
		if (tenancy.dedicated()) {
			throw new RegistrationByInvitationOnlyException();
		}
		return create(request, null);
	}

	/**
	 * Cadastro pelo link de um convite (ORG-05, P21), também na instalação dedicada. A conta recebe o e-mail do convite
	 * já confirmado e entra na organização que convidou, na mesma transação: convite inválido desfaz o cadastro.
	 */
	@Transactional
	public UserResponse registerByInvitation(@Valid RegisterByInvitationRequest request) {
		InvitationRedeemer redeemer = invitations.getIfAvailable();
		if (redeemer == null) {
			throw new IllegalStateException("Nenhum módulo trata convites");
		}
		String email = redeemer.emailFor(request.token());
		return create(request.withEmail(email), userId -> redeemer.redeem(request.token(), userId));
	}

	/** @param invitation nulo no cadastro aberto; no convite, cria o membro depois da conta */
	private UserResponse create(RegisterUserRequest request, Consumer<UUID> invitation) {
		List<OabRegistrationRequest> requestedOab = request.oabRegistrations() == null ? List.of()
				: request.oabRegistrations();
		assertAvailable(request, requestedOab);
		User user = mapper.toEntity(request, passwordEncoder.encode(request.password()));
		if (invitation != null) {
			// O token do convite chegou a este e-mail: o endereço já está provado.
			user.confirmEmail(Instant.now());
		}
		try {
			users.saveAndFlush(user);
			List<OabRegistration> saved = oabRegistrations
				.saveAllAndFlush(mapper.toOabRegistrations(requestedOab, user.getId()));
			// Síncrono: a organização pessoal (ADR-0003) é gravada nesta mesma transação.
			events.publishEvent(new UserRegistered(user.getId()));
			if (invitation == null) {
				emailConfirmation.issue(user);
				auditLog.recordSuccess(IdentityAuditOperation.CADASTRO, user.getId());
			}
			else {
				invitation.accept(user.getId());
				auditLog.recordSuccess(IdentityAuditOperation.CADASTRO_POR_CONVITE, user.getId());
			}
			return mapper.toResponse(user, saved);
		}
		catch (DataIntegrityViolationException ex) {
			throw constraintTranslator.translate(ex);
		}
	}

	private void assertAvailable(RegisterUserRequest request, List<OabRegistrationRequest> requestedOab) {
		if (users.existsByEmail(User.normalizeEmail(request.email()))) {
			throw new EmailAlreadyRegisteredException();
		}
		if (users.existsByCpf(User.normalizeCpf(request.cpf()))) {
			throw new CpfAlreadyRegisteredException();
		}
		boolean oabTaken = requestedOab.stream()
			.anyMatch(oab -> oabRegistrations.existsByNumberAndStateAndType(OabRegistration.normalizeNumber(oab.number()),
					oab.state(), oab.type()));
		if (oabTaken) {
			throw new OabAlreadyRegisteredException();
		}
	}

}
