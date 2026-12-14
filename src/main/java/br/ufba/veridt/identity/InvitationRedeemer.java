package br.ufba.veridt.identity;

import java.util.UUID;

/**
 * Convites de organização, usados pelo cadastro por convite (ORG-05, P21). Definida aqui e implementada pelo
 * {@code organization}, como o {@link MembershipProvider}: o {@code identity} não depende de quem a implementa.
 */
public interface InvitationRedeemer {

	/**
	 * E-mail do convite, que será o da conta nova. Recusa token inválido, expirado, revogado ou já usado com a mesma
	 * resposta, sem revelar qual é o caso.
	 */
	String emailFor(String token);

	/**
	 * Torna o usuário membro da organização do convite, com o papel convidado, e marca o convite como usado. Entra na
	 * transação de quem chama.
	 */
	void redeem(String token, UUID userId);

}
