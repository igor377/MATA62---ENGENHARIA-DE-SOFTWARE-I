package br.ufba.veridt.organization.internal.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Novo escritório (ORG-08). O tipo é texto para que um tipo desconhecido ou proibido responda 422 com código próprio,
 * e não 400.
 */
public record CreateOrganizationRequest(@NotBlank @Size(max = 150) String name, @NotBlank @Size(max = 30) String type) {
}
