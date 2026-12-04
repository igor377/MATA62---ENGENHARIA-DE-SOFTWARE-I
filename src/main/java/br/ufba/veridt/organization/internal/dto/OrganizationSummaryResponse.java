package br.ufba.veridt.organization.internal.dto;

import java.util.UUID;

import br.ufba.veridt.organization.internal.domain.OrganizationType;
import br.ufba.veridt.shared.tenancy.Role;

/**
 * Organização da qual o usuário é membro. {@code name} é nulo na pessoal (a interface exibe "Pessoal"); {@code active}
 * marca a organização ativa da sessão.
 */
public record OrganizationSummaryResponse(UUID id, OrganizationType type, String name, Role role, boolean active) {
}
