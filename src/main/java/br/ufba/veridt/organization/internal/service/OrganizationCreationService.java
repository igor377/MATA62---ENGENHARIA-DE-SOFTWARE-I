package br.ufba.veridt.organization.internal.service;

import java.time.Instant;
import java.util.UUID;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.ufba.veridt.organization.internal.audit.OrganizationAuditOperation;
import br.ufba.veridt.organization.internal.domain.Membership;
import br.ufba.veridt.organization.internal.domain.Organization;
import br.ufba.veridt.organization.internal.domain.OrganizationType;
import br.ufba.veridt.organization.internal.dto.OrganizationSummaryResponse;
import br.ufba.veridt.organization.internal.exception.InvalidOrganizationTypeException;
import br.ufba.veridt.organization.internal.exception.OrganizationCreationUnavailableException;
import br.ufba.veridt.organization.internal.repository.MembershipRepository;
import br.ufba.veridt.organization.internal.repository.OrganizationRepository;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.shared.audit.AuditStream;
import br.ufba.veridt.shared.tenancy.Role;
import br.ufba.veridt.shared.tenancy.TenancyProperties;
import br.ufba.veridt.shared.tenancy.TenantDatabase;

/**
 * Criação de escritório (ORG-08): o usuário logado cria a organização e vira o primeiro administrador, na mesma
 * transação (a verificação da V9 roda no commit). A organização ativa não muda.
 */
@Service
@EnableConfigurationProperties(TenancyProperties.class)
public class OrganizationCreationService {

	private final OrganizationRepository organizations;
	private final MembershipRepository memberships;
	private final TenancyProperties tenancy;
	private final TenantDatabase tenantDatabase;
	private final AuditLog auditLog;

	public OrganizationCreationService(OrganizationRepository organizations, MembershipRepository memberships,
			TenancyProperties tenancy, TenantDatabase tenantDatabase, AuditLog auditLog) {
		this.organizations = organizations;
		this.memberships = memberships;
		this.tenancy = tenancy;
		this.tenantDatabase = tenantDatabase;
		this.auditLog = auditLog;
	}

	@Transactional
	public OrganizationSummaryResponse create(UUID userId, String name, String type) {
		if (tenancy.dedicated()) {
			throw new OrganizationCreationUnavailableException();
		}
		if (!OrganizationType.ESCRITORIO.name().equals(type)) {
			throw new InvalidOrganizationTypeException();
		}
		Instant now = Instant.now();
		Organization organization = organizations
			.saveAndFlush(Organization.shared(OrganizationType.ESCRITORIO, name.strip(), now));
		// A organização nova não é a ativa: o RLS de membro_organizacao só aceita o membro da organização definida.
		tenantDatabase.useOrganization(organization.getId());
		memberships.saveAndFlush(new Membership(organization.getId(), userId, Role.ADMINISTRADOR, now));
		// P14/P15: a criação vai para o fluxo da instalação; o da organização nasce com a gênese (V17).
		auditLog.recordSuccess(AuditStream.installation(), OrganizationAuditOperation.ORGANIZACAO_CRIADA, userId,
				organization.getId(), null);
		return new OrganizationSummaryResponse(organization.getId(), organization.getType(), organization.getName(),
				Role.ADMINISTRADOR, false);
	}

}
