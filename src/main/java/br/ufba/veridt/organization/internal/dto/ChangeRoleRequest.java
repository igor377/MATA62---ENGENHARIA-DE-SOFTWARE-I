package br.ufba.veridt.organization.internal.dto;

import br.ufba.veridt.shared.tenancy.Role;
import jakarta.validation.constraints.NotNull;

/** Novo papel de um membro. */
public record ChangeRoleRequest(@NotNull Role role) {
}
