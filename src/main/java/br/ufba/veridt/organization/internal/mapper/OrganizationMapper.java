package br.ufba.veridt.organization.internal.mapper;

import java.util.UUID;

import org.springframework.stereotype.Component;

import br.ufba.veridt.organization.internal.dto.OrganizationSummaryResponse;
import br.ufba.veridt.organization.internal.repository.MembershipView;

@Component
public class OrganizationMapper {

	public OrganizationSummaryResponse toSummary(MembershipView view, UUID activeOrganizationId) {
		return new OrganizationSummaryResponse(view.organization().getId(), view.organization().getType(),
				view.organization().getName(), view.membership().getRole(),
				view.organization().getId().equals(activeOrganizationId));
	}

}
