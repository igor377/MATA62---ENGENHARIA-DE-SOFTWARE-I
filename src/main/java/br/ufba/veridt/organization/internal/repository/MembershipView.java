package br.ufba.veridt.organization.internal.repository;

import br.ufba.veridt.organization.internal.domain.Membership;
import br.ufba.veridt.organization.internal.domain.Organization;

/** Participação do usuário junto com a organização. */
public record MembershipView(Membership membership, Organization organization) {
}
