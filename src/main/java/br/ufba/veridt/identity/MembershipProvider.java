package br.ufba.veridt.identity;

import java.util.Optional;
import java.util.UUID;

import br.ufba.veridt.shared.tenancy.OrganizationContext;

/**
 * Participações do usuário, lidas no login (ADR-0003). Definida aqui e implementada pelo {@code organization}: o
 * {@code identity} não depende de quem a implementa.
 */
public interface MembershipProvider {

	/**
	 * Organização que fica ativa quando a sessão começa: a última escolhida pelo usuário ou, se nunca escolheu, a
	 * pessoal. Vazio se o usuário não pertence a nenhuma.
	 */
	Optional<OrganizationContext> defaultOrganization(UUID userId);

}
