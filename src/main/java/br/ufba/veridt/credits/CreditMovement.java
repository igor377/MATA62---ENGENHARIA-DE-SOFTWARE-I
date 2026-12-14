package br.ufba.veridt.credits;

import java.time.Instant;
import java.util.UUID;

/**
 * Uma linha do extrato de créditos da organização. {@code userId} é o membro que agiu; {@code balanceAfter} é o saldo
 * da organização logo depois desta movimentação.
 */
public record CreditMovement(UUID id, UUID organizationId, UUID userId, CreditMovementType type, int amount, int balanceAfter,
		CreditOrigin origin, UUID referenceId, String idempotencyKey, Instant createdAt) {
}
