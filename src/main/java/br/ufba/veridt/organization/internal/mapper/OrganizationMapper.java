package br.ufba.veridt.organization.internal.mapper;

import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Component;

import br.ufba.veridt.identity.UserSummary;
import br.ufba.veridt.organization.internal.domain.Invitation;
import br.ufba.veridt.organization.internal.domain.Membership;
import br.ufba.veridt.organization.internal.dto.InvitationResponse;
import br.ufba.veridt.organization.internal.dto.MemberResponse;
import br.ufba.veridt.organization.internal.dto.OrganizationSummaryResponse;
import br.ufba.veridt.organization.internal.repository.MembershipView;

@Component
public class OrganizationMapper {

	public MemberResponse toMember(Membership member, UserSummary user) {
		return new MemberResponse(member.getUserId(), user.fullName(), user.email(), member.getRole(),
				member.getJoinedAt());
	}

	public InvitationResponse toInvitation(Invitation invitation, Instant now) {
		return new InvitationResponse(invitation.getId(), invitation.getEmail(), invitation.getRole(),
				invitation.getCreatedAt(), invitation.getExpiresAt(), invitation.isExpired(now));
	}

	public OrganizationSummaryResponse toSummary(MembershipView view, UUID activeOrganizationId) {
		return new OrganizationSummaryResponse(view.organization().getId(), view.organization().getType(),
				view.organization().getName(), view.membership().getRole(),
				view.organization().getId().equals(activeOrganizationId));
	}

}
