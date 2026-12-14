package br.ufba.veridt.organization.internal.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.ufba.veridt.identity.UserDirectory;
import br.ufba.veridt.identity.UserSessions;
import br.ufba.veridt.identity.UserSummary;
import br.ufba.veridt.organization.internal.audit.OrganizationAuditOperation;
import br.ufba.veridt.organization.internal.domain.Membership;
import br.ufba.veridt.organization.internal.domain.Organization;
import br.ufba.veridt.organization.internal.domain.OrganizationType;
import br.ufba.veridt.organization.internal.dto.MemberResponse;
import br.ufba.veridt.organization.internal.exception.LastAdministratorException;
import br.ufba.veridt.organization.internal.exception.MemberNotFoundException;
import br.ufba.veridt.organization.internal.exception.OrganizationNotFoundException;
import br.ufba.veridt.organization.internal.exception.PersonalOrganizationException;
import br.ufba.veridt.organization.internal.mapper.OrganizationMapper;
import br.ufba.veridt.organization.internal.repository.MembershipRepository;
import br.ufba.veridt.organization.internal.repository.OrganizationRepository;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.shared.tenancy.Role;

/**
 * Membros da organização ativa (ORG-05, ORG-06): listar, trocar papel e remover. A organização nunca fica sem
 * administrador. Trocar o papel ou remover encerra todas as sessões do membro depois do commit, porque o papel fica
 * guardado na sessão.
 */
@Service
public class MemberService {

	private final MembershipRepository memberships;
	private final OrganizationRepository organizations;
	private final UserDirectory users;
	private final UserSessions sessions;
	private final OrganizationMapper mapper;
	private final AuditLog auditLog;

	public MemberService(MembershipRepository memberships, OrganizationRepository organizations, UserDirectory users,
			UserSessions sessions, OrganizationMapper mapper, AuditLog auditLog) {
		this.memberships = memberships;
		this.organizations = organizations;
		this.users = users;
		this.sessions = sessions;
		this.mapper = mapper;
		this.auditLog = auditLog;
	}

	@Transactional(readOnly = true)
	public List<MemberResponse> list(UUID organizationId) {
		List<Membership> members = memberships.findByOrganizationIdOrderByJoinedAtAscIdAsc(organizationId);
		Map<UUID, UserSummary> summaries = users.findAll(members.stream().map(Membership::getUserId).toList())
			.stream()
			.collect(Collectors.toMap(UserSummary::id, Function.identity()));
		return members.stream()
			.filter(member -> summaries.containsKey(member.getUserId()))
			.map(member -> mapper.toMember(member, summaries.get(member.getUserId())))
			.toList();
	}

	@Transactional
	public MemberResponse changeRole(UUID organizationId, UUID actorId, String rawUserId, Role role) {
		sharedOrganization(organizationId);
		Membership member = member(organizationId, rawUserId);
		if (member.getRole() != role) {
			if (member.getRole() == Role.ADMINISTRADOR) {
				assertAnotherAdministrator(organizationId);
			}
			member.changeRole(role);
			memberships.flush();
			sessions.endAllAfterCommit(member.getUserId());
			auditLog.recordSuccess(OrganizationAuditOperation.PAPEL_ALTERADO, actorId, member.getUserId());
		}
		UserSummary summary = users.find(member.getUserId()).orElseThrow(MemberNotFoundException::new);
		return mapper.toMember(member, summary);
	}

	@Transactional
	public void remove(UUID organizationId, UUID actorId, String rawUserId) {
		sharedOrganization(organizationId);
		Membership member = member(organizationId, rawUserId);
		if (member.getRole() == Role.ADMINISTRADOR) {
			assertAnotherAdministrator(organizationId);
		}
		memberships.delete(member);
		memberships.flush();
		sessions.endAllAfterCommit(member.getUserId());
		auditLog.recordSuccess(OrganizationAuditOperation.MEMBRO_REMOVIDO, actorId, member.getUserId());
	}

	/**
	 * Trava a organização e conta os administradores. A trava dura até o commit: uma segunda remoção simultânea espera
	 * e, ao contar, já enxerga a primeira. A verificação deferida da V9 continua como segunda barreira.
	 */
	private void assertAnotherAdministrator(UUID organizationId) {
		organizations.lockForMemberChange(organizationId).orElseThrow(OrganizationNotFoundException::new);
		if (memberships.countByOrganizationIdAndRole(organizationId, Role.ADMINISTRADOR) <= 1) {
			throw new LastAdministratorException();
		}
	}

	private Membership member(UUID organizationId, String rawUserId) {
		return Ids.canonical(rawUserId)
			.flatMap(userId -> memberships.findByOrganizationIdAndUserId(organizationId, userId))
			.orElseThrow(MemberNotFoundException::new);
	}

	/** Na pessoal, o dono é o único membro e administrador (V9). */
	private Organization sharedOrganization(UUID organizationId) {
		Organization organization = organizations.findById(organizationId)
			.orElseThrow(OrganizationNotFoundException::new);
		if (organization.getType() == OrganizationType.PESSOAL) {
			throw new PersonalOrganizationException();
		}
		return organization;
	}

}
