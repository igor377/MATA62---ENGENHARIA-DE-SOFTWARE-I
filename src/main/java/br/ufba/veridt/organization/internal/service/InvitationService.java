package br.ufba.veridt.organization.internal.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.ufba.veridt.identity.InvitationRedeemer;
import br.ufba.veridt.identity.UserDirectory;
import br.ufba.veridt.identity.UserSummary;
import br.ufba.veridt.notification.EmailRequested;
import br.ufba.veridt.notification.EmailType;
import br.ufba.veridt.organization.internal.audit.OrganizationAuditOperation;
import br.ufba.veridt.organization.internal.config.OrganizationProperties;
import br.ufba.veridt.organization.internal.domain.Invitation;
import br.ufba.veridt.organization.internal.domain.Membership;
import br.ufba.veridt.organization.internal.domain.Organization;
import br.ufba.veridt.organization.internal.domain.OrganizationType;
import br.ufba.veridt.organization.internal.dto.InvitationResponse;
import br.ufba.veridt.organization.internal.exception.AlreadyMemberException;
import br.ufba.veridt.organization.internal.exception.InvalidInvitationException;
import br.ufba.veridt.organization.internal.exception.InvitationForAnotherEmailException;
import br.ufba.veridt.organization.internal.exception.InvitationNotFoundException;
import br.ufba.veridt.organization.internal.exception.OrganizationNotFoundException;
import br.ufba.veridt.organization.internal.exception.PersonalOrganizationException;
import br.ufba.veridt.organization.internal.mapper.OrganizationMapper;
import br.ufba.veridt.organization.internal.repository.InvitationRepository;
import br.ufba.veridt.organization.internal.repository.MembershipRepository;
import br.ufba.veridt.organization.internal.repository.OrganizationRepository;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.shared.audit.AuditStream;
import br.ufba.veridt.shared.error.exception.TooManyRequestsException;
import br.ufba.veridt.shared.ratelimit.AttemptLimiter;
import br.ufba.veridt.shared.tenancy.Role;
import br.ufba.veridt.shared.tenancy.TenantDatabase;

/**
 * Convites (ORG-05, P20): o administrador convida um e-mail com um papel; quem tem conta aceita logado, e quem não tem
 * se cadastra pelo link (o {@code identity} chama {@link InvitationRedeemer}). O token vai só no e-mail.
 */
@Service
public class InvitationService implements InvitationRedeemer {

	private static final Duration HOUR = Duration.ofHours(1);

	private final InvitationRepository invitations;
	private final OrganizationRepository organizations;
	private final MembershipRepository memberships;
	private final UserDirectory users;
	private final ApplicationEventPublisher events;
	private final OrganizationProperties properties;
	private final OrganizationMapper mapper;
	private final AuditLog auditLog;
	private final TenantDatabase tenantDatabase;
	private final AttemptLimiter limiter;

	public InvitationService(InvitationRepository invitations, OrganizationRepository organizations,
			MembershipRepository memberships, UserDirectory users, ApplicationEventPublisher events,
			OrganizationProperties properties, OrganizationMapper mapper, AuditLog auditLog,
			TenantDatabase tenantDatabase, AttemptLimiter limiter) {
		this.invitations = invitations;
		this.organizations = organizations;
		this.memberships = memberships;
		this.users = users;
		this.events = events;
		this.properties = properties;
		this.mapper = mapper;
		this.auditLog = auditLog;
		this.tenantDatabase = tenantDatabase;
		this.limiter = limiter;
	}

	/** Convida o e-mail para a organização ativa. Um convite pendente para o mesmo e-mail é revogado. */
	@Transactional
	public InvitationResponse invite(UUID organizationId, UUID actorId, String email, Role role) {
		Organization organization = sharedOrganization(organizationId);
		String normalized = Invitation.normalizeEmail(email);
		users.findIdByEmail(normalized)
			.flatMap(userId -> memberships.findByOrganizationIdAndUserId(organizationId, userId))
			.ifPresent(member -> {
				throw new AlreadyMemberException();
			});
		requireSendingAllowed(organizationId, actorId, normalized);
		Instant now = Instant.now();
		invitations.findPendingForUpdate(organizationId, normalized).ifPresent(previous -> previous.revoke(now));
		// O índice de convite pendente é conferido no INSERT: a revogação precisa chegar antes ao banco.
		invitations.flush();
		return issue(organization, normalized, role, actorId, now);
	}

	@Transactional(readOnly = true)
	public List<InvitationResponse> listPending(UUID organizationId) {
		Instant now = Instant.now();
		return invitations.findPending(organizationId).stream().map(i -> mapper.toInvitation(i, now)).toList();
	}

	/** Revoga o convite e manda outro, com novo token e nova validade, para o mesmo e-mail e papel. */
	@Transactional
	public InvitationResponse resend(UUID organizationId, UUID actorId, String rawInvitationId) {
		Organization organization = sharedOrganization(organizationId);
		Invitation previous = pending(organizationId, rawInvitationId);
		requireSendingAllowed(organizationId, actorId, previous.getEmail());
		Instant now = Instant.now();
		previous.revoke(now);
		invitations.flush();
		return issue(organization, previous.getEmail(), previous.getRole(), actorId, now);
	}

	@Transactional
	public void revoke(UUID organizationId, UUID actorId, String rawInvitationId) {
		Invitation invitation = pending(organizationId, rawInvitationId);
		invitation.revoke(Instant.now());
		auditLog.recordSuccess(OrganizationAuditOperation.CONVITE_REVOGADO, actorId, invitation.getId());
	}

	/**
	 * Aceite por quem já tem conta (logado). O e-mail da conta precisa ser o do convite. A organização entra na lista
	 * do usuário, sem virar a ativa.
	 *
	 * @return a organização do convite
	 */
	@Transactional
	public UUID accept(UUID userId, String token) {
		Invitation invitation = usable(token);
		String email = users.find(userId).map(UserSummary::email).orElseThrow(InvalidInvitationException::new);
		if (!invitation.getEmail().equals(Invitation.normalizeEmail(email))) {
			throw new InvitationForAnotherEmailException();
		}
		join(invitation, userId);
		return invitation.getOrganizationId();
	}

	@Override
	@Transactional
	public String emailFor(String token) {
		return usable(token).getEmail();
	}

	@Override
	@Transactional
	public void redeem(String token, UUID userId) {
		join(usable(token), userId);
	}

	private InvitationResponse issue(Organization organization, String email, Role role, UUID actorId, Instant now) {
		String[] token = InvitationTokens.issue(organization.getId());
		Invitation invitation = invitations.saveAndFlush(new Invitation(organization.getId(), email, role, token[1],
				actorId, now, properties.invitationValidity()));
		events.publishEvent(new EmailRequested(email, EmailType.CONVITE_ORGANIZACAO,
				Map.of("organizacao", organization.getName(), "papel", label(role), "link",
						properties.invitationUrl() + "?token=" + token[0], "validadeDias",
						String.valueOf(properties.invitationValidity().toDays()))));
		auditLog.recordSuccess(OrganizationAuditOperation.CONVITE_ENVIADO, actorId, invitation.getId());
		return mapper.toInvitation(invitation, now);
	}

	/**
	 * Cada convite dispara um e-mail para um endereço escolhido por quem convida: sem limite, serviria para encher a
	 * caixa de terceiros (FIM-04).
	 */
	private void requireSendingAllowed(UUID organizationId, UUID actorId, String email) {
		String organizationKey = "convite:organizacao:" + organizationId;
		AttemptLimiter.Decision decision = limiter.acquire(organizationKey, properties.invitationsPerHour(), HOUR);
		if (decision.allowed()) {
			decision = limiter.acquire("convite:email:" + email, properties.invitationsPerEmailPerHour(), HOUR);
			if (decision.allowed()) {
				return;
			}
			limiter.release(organizationKey);
		}
		if (decision.firstRejection()) {
			auditLog.recordFailure(AuditStream.organization(organizationId), OrganizationAuditOperation.CONVITE_ENVIADO,
					actorId, null, "LIMITE_DE_TENTATIVAS");
		}
		throw new TooManyRequestsException(decision.retryAfter());
	}

	/**
	 * Convite que ainda pode ser aceito, travado até o fim da transação. Quem aceita não está na organização do convite:
	 * ela vem no token e é definida no banco antes da busca (RLS).
	 */
	private Invitation usable(String token) {
		InvitationTokens.Parsed parsed = InvitationTokens.parse(token).orElseThrow(this::invalid);
		tenantDatabase.useOrganization(parsed.organizationId());
		Instant now = Instant.now();
		return invitations.findByTokenHashForUpdate(parsed.secretHash())
			.filter(invitation -> invitation.getOrganizationId().equals(parsed.organizationId()))
			.filter(invitation -> invitation.isUsable(now))
			.orElseThrow(this::invalid);
	}

	private void join(Invitation invitation, UUID userId) {
		if (memberships.findByOrganizationIdAndUserId(invitation.getOrganizationId(), userId).isPresent()) {
			throw new AlreadyMemberException();
		}
		Instant now = Instant.now();
		memberships.saveAndFlush(new Membership(invitation.getOrganizationId(), userId, invitation.getRole(), now));
		invitation.accept(userId, now);
		// Fluxo da organização do convite, que não é a ativa de quem aceita.
		auditLog.recordSuccess(AuditStream.organization(invitation.getOrganizationId()),
				OrganizationAuditOperation.CONVITE_ACEITO, userId, invitation.getId(), null);
	}

	private Invitation pending(UUID organizationId, String rawInvitationId) {
		return Ids.canonical(rawInvitationId)
			.flatMap(id -> invitations.findPendingByIdForUpdate(organizationId, id))
			.orElseThrow(InvitationNotFoundException::new);
	}

	/** A organização pessoal tem só o dono (V9): não recebe convites. */
	private Organization sharedOrganization(UUID organizationId) {
		Organization organization = organizations.findById(organizationId)
			.orElseThrow(OrganizationNotFoundException::new);
		if (organization.getType() == OrganizationType.PESSOAL) {
			throw new PersonalOrganizationException();
		}
		return organization;
	}

	/** Registra a tentativa sem usuário nem convite: o token não identifica com segurança a quem pertence. */
	private InvalidInvitationException invalid() {
		auditLog.recordFailure(AuditStream.installation(), OrganizationAuditOperation.CONVITE_ACEITO, null, null,
				"CONVITE_INVALIDO");
		return new InvalidInvitationException();
	}

	private static String label(Role role) {
		return switch (role) {
			case ADMINISTRADOR -> "Administrador";
			case REGISTRADOR -> "Registrador";
			case CONSULTA -> "Consulta";
		};
	}

}
