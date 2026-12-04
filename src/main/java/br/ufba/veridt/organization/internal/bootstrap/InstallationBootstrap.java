package br.ufba.veridt.organization.internal.bootstrap;

import java.time.Instant;
import java.util.UUID;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.DependsOn;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import br.ufba.veridt.identity.AdministratorProvisioning;
import br.ufba.veridt.organization.internal.audit.OrganizationAuditOperation;
import br.ufba.veridt.organization.internal.domain.Membership;
import br.ufba.veridt.organization.internal.domain.Organization;
import br.ufba.veridt.organization.internal.domain.OrganizationType;
import br.ufba.veridt.organization.internal.repository.MembershipRepository;
import br.ufba.veridt.organization.internal.repository.OrganizationRepository;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.shared.tenancy.InstallationModeGuard;
import br.ufba.veridt.shared.tenancy.Role;
import br.ufba.veridt.shared.tenancy.TenancyProperties;
import br.ufba.veridt.shared.tenancy.TenantDatabase;

/**
 * Instalação dedicada (TEN-09): na subida, cria a única organização e o primeiro administrador, com os dados de
 * {@code veridt.tenancy.installation.*}. Roda em toda subida e não repete o que já existe. Depende do
 * {@link InstallationModeGuard}, que já gravou o modo e a organização no banco: é o que libera o tipo instituição
 * pública (V15).
 */
@Component
@DependsOn("installationModeGuard")
@ConditionalOnProperty(prefix = "veridt.tenancy", name = "mode", havingValue = "DEDICATED")
@EnableConfigurationProperties(TenancyProperties.class)
class InstallationBootstrap implements SmartInitializingSingleton {

	private final TenancyProperties properties;
	private final OrganizationRepository organizations;
	private final MembershipRepository memberships;
	private final AdministratorProvisioning administrators;
	private final TenantDatabase tenantDatabase;
	private final AuditLog auditLog;
	private final TransactionTemplate transaction;

	InstallationBootstrap(TenancyProperties properties, OrganizationRepository organizations,
			MembershipRepository memberships, AdministratorProvisioning administrators, TenantDatabase tenantDatabase,
			AuditLog auditLog, PlatformTransactionManager transactionManager) {
		this.properties = properties;
		this.organizations = organizations;
		this.memberships = memberships;
		this.administrators = administrators;
		this.tenantDatabase = tenantDatabase;
		this.auditLog = auditLog;
		this.transaction = new TransactionTemplate(transactionManager);
	}

	@Override
	public void afterSingletonsInstantiated() {
		transaction.executeWithoutResult(status -> bootstrap());
	}

	private void bootstrap() {
		TenancyProperties.Installation installation = properties.installation();
		UUID organizationId = installation.organizationId();
		Instant now = Instant.now();
		tenantDatabase.useOrganization(organizationId);
		boolean created = false;
		if (!organizations.existsById(organizationId)) {
			organizations.saveAndFlush(Organization.installation(organizationId,
					OrganizationType.valueOf(installation.organizationType()), installation.organizationName(), now));
			created = true;
		}
		UUID adminId = administrators.provision(installation.adminName(), installation.adminEmail(),
				installation.adminCpf());
		if (memberships.findByOrganizationIdAndUserId(organizationId, adminId).isEmpty()) {
			memberships.saveAndFlush(new Membership(organizationId, adminId, Role.ADMINISTRADOR, now));
		}
		if (created) {
			auditLog.recordSuccess(OrganizationAuditOperation.INSTALACAO_CONFIGURADA, adminId, organizationId);
		}
	}

}
