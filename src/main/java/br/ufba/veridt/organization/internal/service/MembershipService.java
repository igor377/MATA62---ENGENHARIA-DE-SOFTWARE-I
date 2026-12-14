package br.ufba.veridt.organization.internal.service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.ufba.veridt.identity.MembershipProvider;
import br.ufba.veridt.organization.internal.audit.OrganizationAuditOperation;
import br.ufba.veridt.organization.internal.domain.Membership;
import br.ufba.veridt.organization.internal.dto.OrganizationSummaryResponse;
import br.ufba.veridt.organization.internal.exception.OrganizationNotFoundException;
import br.ufba.veridt.organization.internal.mapper.OrganizationMapper;
import br.ufba.veridt.organization.internal.repository.MembershipRepository;
import br.ufba.veridt.organization.internal.repository.MembershipView;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.shared.audit.AuditStream;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.TenantDatabase;

/**
 * Participações do usuário e organização ativa (ADR-0003). Implementa a interface que o {@code identity} usa no login,
 * sem que ele dependa deste módulo.
 */
@Service
public class MembershipService implements MembershipProvider {

	private final MembershipRepository memberships;
	private final OrganizationMapper mapper;
	private final AuditLog auditLog;
	private final TenantDatabase tenantDatabase;

	public MembershipService(MembershipRepository memberships, OrganizationMapper mapper, AuditLog auditLog,
			TenantDatabase tenantDatabase) {
		this.memberships = memberships;
		this.mapper = mapper;
		this.auditLog = auditLog;
		this.tenantDatabase = tenantDatabase;
	}

	/** A última organização escolhida ou, se o usuário nunca escolheu, a pessoal. */
	@Override
	@Transactional(readOnly = true)
	public Optional<OrganizationContext> defaultOrganization(UUID userId) {
		// No login ainda não há organização: o RLS deixa o usuário ver as próprias participações.
		tenantDatabase.useUser(userId);
		List<MembershipView> views = memberships.findViewsByUserId(userId);
		Optional<MembershipView> chosen = views.stream().filter(view -> view.membership().getSelectedAt() != null)
			.findFirst()
			.or(() -> views.stream().filter(view -> userId.equals(view.organization().getPersonalUserId())).findFirst())
			.or(() -> views.stream().findFirst());
		return chosen.map(view -> new OrganizationContext(view.organization().getId(), view.membership().getRole()));
	}

	@Transactional(readOnly = true)
	public List<OrganizationSummaryResponse> list(UUID userId, UUID activeOrganizationId) {
		tenantDatabase.useUser(userId);
		return memberships.findViewsByUserId(userId).stream()
			.map(view -> mapper.toSummary(view, activeOrganizationId))
			.toList();
	}

	/**
	 * Troca a organização ativa. Quem não é membro recebe 404, igual a uma organização inexistente. A escolha é
	 * guardada para o próximo login.
	 */
	@Transactional
	public OrganizationContext select(UUID userId, String organizationId) {
		UUID id = parse(organizationId);
		tenantDatabase.useUser(userId);
		Membership membership = memberships.findViewsByUserId(userId).stream()
			.filter(view -> view.organization().getId().equals(id))
			.map(MembershipView::membership)
			.findFirst()
			.orElseThrow(OrganizationNotFoundException::new);
		// O RLS só deixa alterar membros da organização definida: a de destino, cuja participação já foi conferida.
		tenantDatabase.useOrganization(id);
		membership.select(Instant.now());
		// Vai para o fluxo da organização de destino; a thread ainda tem a anterior.
		auditLog.recordSuccess(AuditStream.organization(id), OrganizationAuditOperation.TROCA_ORGANIZACAO_ATIVA, userId,
				id, null);
		return new OrganizationContext(id, membership.getRole());
	}

	private static UUID parse(String raw) {
		try {
			UUID id = UUID.fromString(raw);
			if (id.toString().equalsIgnoreCase(raw)) {
				return id;
			}
		}
		catch (IllegalArgumentException ex) {
			// Cai no 404 abaixo.
		}
		throw new OrganizationNotFoundException();
	}

}
