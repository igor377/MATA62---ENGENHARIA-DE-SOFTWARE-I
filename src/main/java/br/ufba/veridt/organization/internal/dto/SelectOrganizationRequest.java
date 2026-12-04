package br.ufba.veridt.organization.internal.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Pedido de troca da organização ativa. Texto, para que um ID inválido responda 404 como um inexistente. */
public record SelectOrganizationRequest(@NotBlank @Size(max = 64) String organizationId) {
}
