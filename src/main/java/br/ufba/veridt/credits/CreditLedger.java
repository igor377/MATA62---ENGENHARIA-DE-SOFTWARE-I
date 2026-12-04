package br.ufba.veridt.credits;

import java.util.UUID;

/**
 * Saldo de créditos de cada organização (CRE-02, TEN-02), compartilhado pelos membros. Cada movimentação guarda também
 * o membro que comprou ou consumiu. O saldo nunca fica negativo, mesmo com débitos simultâneos, e cada
 * operação é idempotente pela chave: repetir a mesma chave devolve a movimentação já feita, sem novo efeito. As
 * operações participam da transação de quem chama.
 */
public interface CreditLedger {

	int balance(UUID organizationId);

	/**
	 * @throws IdempotencyKeyConflictException se a chave já foi usada em outra operação
	 */
	CreditMovement credit(UUID organizationId, UUID userId, int amount, CreditOrigin origin, UUID referenceId, String idempotencyKey);

	/**
	 * @throws InsufficientCreditsException se o saldo não cobre a quantidade; nada é alterado
	 * @throws IdempotencyKeyConflictException se a chave já foi usada em outra operação
	 */
	CreditMovement debit(UUID organizationId, UUID userId, int amount, CreditOrigin origin, UUID referenceId, String idempotencyKey);

}
