package br.ufba.veridt.credits.internal.dto;

import java.time.Instant;
import java.util.UUID;

/** @param grantedBy administrador que concedeu */
public record ContractGrantResponse(UUID id, int quantity, String justification, UUID grantedBy,
		Instant createdAt) {
}
