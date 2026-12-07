package br.ufba.veridt.credits.internal.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Concessão de créditos por contrato (IMP-02). A justificativa fica com a concessão, nunca na auditoria. */
public record ContractGrantRequest(@NotNull @Min(1) @Max(1_000_000) Integer quantity,
		@NotBlank @Size(max = 500) String justification) {
}
