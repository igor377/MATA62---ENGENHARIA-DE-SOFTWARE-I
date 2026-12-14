package br.ufba.veridt.shared.audit;

import java.util.Objects;
import java.util.UUID;

import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Role;

/**
 * Fluxo da auditoria (AUD-02, P14/P15): o da instalação, sem organização (login, cadastro, tarefas do sistema, criação
 * de organização), ou o de uma organização. Cada fluxo tem a sua cadeia de hashes.
 *
 * @param organizationId nulo no fluxo da instalação
 */
public record AuditStream(UUID organizationId) {

	public static AuditStream installation() {
		return new AuditStream(null);
	}

	public static AuditStream organization(UUID organizationId) {
		return new AuditStream(Objects.requireNonNull(organizationId));
	}

	/** O da organização ativa da thread, ou o da instalação quando não há. */
	public static AuditStream current() {
		OrganizationContext context = OrganizationContext.current();
		return context == null ? installation() : organization(context.organizationId());
	}

	public boolean isInstallation() {
		return organizationId == null;
	}

	/** Organização no contexto da thread para ler este fluxo sob o RLS: nenhuma no da instalação. */
	OrganizationContext readContext() {
		return organizationId == null ? null
				: new OrganizationContext(organizationId, Role.ADMINISTRADOR);
	}

}
