package br.ufba.veridt.organization.internal.service;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.ufba.veridt.organization.internal.audit.OrganizationAuditOperation;
import br.ufba.veridt.organization.internal.domain.Membership;
import br.ufba.veridt.organization.internal.domain.Organization;
import br.ufba.veridt.organization.internal.domain.Role;
import br.ufba.veridt.organization.internal.repository.MembershipRepository;
import br.ufba.veridt.organization.internal.repository.OrganizationRepository;
import br.ufba.veridt.shared.audit.AuditLog;

/**
 * Organização pessoal (ADR-0003): todo usuário tem uma, da qual é o único membro e administrador. Entra na transação de
 * quem chama (o cadastro); o trigger da V9 confere os membros no commit.
 */
@Service
public class PersonalOrganizationService {

	private final OrganizationRepository organizations;
	private final MembershipRepository memberships;
	private final AuditLog auditLog;

	public PersonalOrganizationService(OrganizationRepository organizations, MembershipRepository memberships,
			AuditLog auditLog) {
		this.organizations = organizations;
		this.memberships = memberships;
		this.auditLog = auditLog;
	}

	/** Cria a organização pessoal do usuário, ou devolve a existente: chamar de novo não tem efeito. */
	@Transactional
	public UUID createFor(UUID userId) {
		Optional<Organization> existing = organizations.findByPersonalUserId(userId);
		if (existing.isPresent()) {
			return existing.get().getId();
		}
		Instant now = Instant.now();
		Organization organization = organizations.saveAndFlush(Organization.personal(userId, now));
		memberships.saveAndFlush(new Membership(organization.getId(), userId, Role.ADMINISTRADOR, now));
		auditLog.recordSuccess(OrganizationAuditOperation.ORGANIZACAO_PESSOAL_CRIADA, userId, organization.getId());
		return organization.getId();
	}

}
