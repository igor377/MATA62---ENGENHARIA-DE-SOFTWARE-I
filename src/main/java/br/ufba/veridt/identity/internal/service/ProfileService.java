package br.ufba.veridt.identity.internal.service;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import br.ufba.veridt.identity.internal.audit.IdentityAuditOperation;
import br.ufba.veridt.identity.internal.config.RateLimitProperties;
import br.ufba.veridt.identity.internal.domain.OabRegistration;
import br.ufba.veridt.identity.internal.domain.OabRegistrationType;
import br.ufba.veridt.identity.internal.domain.User;
import br.ufba.veridt.identity.internal.domain.UserType;
import br.ufba.veridt.identity.internal.dto.ChangePasswordRequest;
import br.ufba.veridt.identity.internal.dto.OabRegistrationRequest;
import br.ufba.veridt.identity.internal.dto.UpdateOabRegistrationsRequest;
import br.ufba.veridt.identity.internal.dto.UpdateProfileRequest;
import br.ufba.veridt.identity.internal.dto.UserResponse;
import br.ufba.veridt.identity.internal.event.PasswordChanged;
import br.ufba.veridt.identity.internal.event.ProfileChanged;
import br.ufba.veridt.identity.internal.exception.OabAlreadyRegisteredException;
import br.ufba.veridt.identity.internal.exception.OabRegistrationsOnlyForLawyerException;
import br.ufba.veridt.identity.internal.exception.RegistrationConstraintTranslator;
import br.ufba.veridt.identity.internal.exception.WrongCurrentPasswordException;
import br.ufba.veridt.identity.internal.mapper.UserMapper;
import br.ufba.veridt.identity.internal.repository.OabRegistrationRepository;
import br.ufba.veridt.identity.internal.repository.UserRepository;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.shared.error.exception.TooManyRequestsException;
import br.ufba.veridt.shared.error.exception.UnauthorizedException;
import br.ufba.veridt.shared.ratelimit.AttemptLimiter;
import br.ufba.veridt.shared.validation.Uf;
import jakarta.validation.Valid;

/**
 * Edição do perfil pelo próprio usuário: o nome, a senha e, para advogado, as inscrições na OAB. E-mail, CPF e tipo
 * continuam como no cadastro.
 */
@Service
@Validated
public class ProfileService {

	private static final String SENHA_ATUAL_INCORRETA = "SENHA_ATUAL_INCORRETA";
	private static final String LIMITE_DE_TENTATIVAS = "LIMITE_DE_TENTATIVAS";

	private final UserRepository users;
	private final OabRegistrationRepository oabRegistrations;
	private final UserMapper mapper;
	private final PasswordEncoder passwordEncoder;
	private final ApplicationEventPublisher events;
	private final AuditLog auditLog;
	private final AttemptLimiter limiter;
	private final RateLimitProperties limits;
	private final RegistrationConstraintTranslator constraintTranslator;

	public ProfileService(UserRepository users, OabRegistrationRepository oabRegistrations, UserMapper mapper,
			PasswordEncoder passwordEncoder, ApplicationEventPublisher events, AuditLog auditLog,
			AttemptLimiter limiter, RateLimitProperties limits, RegistrationConstraintTranslator constraintTranslator) {
		this.users = users;
		this.oabRegistrations = oabRegistrations;
		this.mapper = mapper;
		this.passwordEncoder = passwordEncoder;
		this.events = events;
		this.auditLog = auditLog;
		this.limiter = limiter;
		this.limits = limits;
		this.constraintTranslator = constraintTranslator;
	}

	/**
	 * Registros já feitos guardam o nome do momento da captura e não mudam. As outras sessões do usuário recebem o nome
	 * novo no acesso seguinte.
	 */
	@Transactional
	public UserResponse updateProfile(UUID userId, @Valid UpdateProfileRequest request, String currentSessionId) {
		User user = find(userId);
		user.changeFullName(request.fullName());
		events.publishEvent(new ProfileChanged(userId, currentSessionId));
		auditLog.recordSuccess(IdentityAuditOperation.ALTERACAO_PERFIL, userId);
		return mapper.toResponse(user, oabRegistrations.findByUserId(userId));
	}

	/**
	 * Confere a senha atual e grava a nova. As outras sessões do usuário são encerradas depois do commit; a de quem
	 * trocou continua, e o chamador troca o ID dela. Senhas atuais erradas são limitadas por conta, como no login.
	 */
	@Transactional
	public void changePassword(UUID userId, @Valid ChangePasswordRequest request, String currentSessionId) {
		User user = find(userId);
		String key = "troca-senha:" + userId;
		AttemptLimiter.Decision decision = limiter.acquire(key, limits.passwordChangePerAccount(),
				limits.loginWindow());
		if (!decision.allowed()) {
			if (decision.firstRejection()) {
				auditLog.recordFailure(IdentityAuditOperation.ALTERACAO_SENHA, userId, LIMITE_DE_TENTATIVAS);
			}
			throw new TooManyRequestsException(decision.retryAfter());
		}
		if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
			auditLog.recordFailure(IdentityAuditOperation.ALTERACAO_SENHA, userId, SENHA_ATUAL_INCORRETA);
			throw new WrongCurrentPasswordException();
		}
		limiter.reset(key);
		user.changePassword(passwordEncoder.encode(request.newPassword()));
		events.publishEvent(new PasswordChanged(userId, currentSessionId));
		auditLog.recordSuccess(IdentityAuditOperation.ALTERACAO_SENHA, userId);
	}

	/**
	 * Substitui as inscrições do advogado pela lista enviada: nova suplementar, transferência da principal, estágio que
	 * vira principal, cancelamento ou correção. As inscrições que continuam não são regravadas.
	 * <p>
	 * As que saíram são apagadas, com flush, antes de inserir as novas: o índice de uma principal por usuário não é
	 * adiável, e o Hibernate insere antes de apagar. A exigência de ao menos uma inscrição é conferida no commit.
	 */
	@Transactional
	public UserResponse updateOabRegistrations(UUID userId, @Valid UpdateOabRegistrationsRequest request) {
		User user = find(userId);
		if (user.getType() != UserType.ADVOGADO) {
			throw new OabRegistrationsOnlyForLawyerException();
		}
		List<OabRegistration> current = oabRegistrations.findByUserId(userId);
		Set<Key> requested = request.oabRegistrations().stream().map(Key::of).collect(Collectors.toSet());
		Set<Key> kept = current.stream().map(Key::of).filter(requested::contains).collect(Collectors.toSet());
		List<OabRegistration> removed = current.stream().filter(oab -> !kept.contains(Key.of(oab))).toList();
		List<Key> added = requested.stream().filter(key -> !kept.contains(key)).toList();
		if (added.stream().anyMatch(key -> oabRegistrations.existsByNumberAndStateAndType(key.number(), key.state(),
				key.type()))) {
			throw new OabAlreadyRegisteredException();
		}
		try {
			oabRegistrations.deleteAll(removed);
			oabRegistrations.flush();
			oabRegistrations.saveAllAndFlush(
					added.stream().map(key -> new OabRegistration(userId, key.number(), key.state(), key.type())).toList());
		}
		catch (DataIntegrityViolationException ex) {
			throw constraintTranslator.translate(ex);
		}
		auditLog.recordSuccess(IdentityAuditOperation.ALTERACAO_INSCRICOES_OAB, userId);
		return mapper.toResponse(user, oabRegistrations.findByUserId(userId));
	}

	/** Inscrição como o banco a distingue: número sem zeros à esquerda, UF e tipo. */
	private record Key(String number, Uf state, OabRegistrationType type) {

		static Key of(OabRegistrationRequest request) {
			return new Key(OabRegistration.normalizeNumber(request.number()), request.state(), request.type());
		}

		static Key of(OabRegistration registration) {
			return new Key(registration.getNumber(), registration.getState(), registration.getType());
		}

	}

	/** Conta removida com a sessão ainda aberta: trata como sessão inválida, como o {@code GET /api/me}. */
	private User find(UUID userId) {
		return users.findById(userId)
			.orElseThrow(() -> new UnauthorizedException("NAO_AUTENTICADO", "Autenticação necessária."));
	}

}
