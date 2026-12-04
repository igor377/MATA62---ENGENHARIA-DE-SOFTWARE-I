package br.ufba.veridt.identity;

import java.util.UUID;

/**
 * Conta do primeiro administrador de uma instalação dedicada (TEN-09), criada na subida com os dados informados pelo
 * operador. Usada pelo {@code organization} sem depender da parte interna deste módulo.
 */
public interface AdministratorProvisioning {

	/**
	 * Cria a conta, com o e-mail já confirmado e sem senha utilizável, e envia o link para definir a senha. Se o e-mail
	 * já tiver conta, devolve a existente sem alterá-la. Entra na transação de quem chama.
	 *
	 * @return o ID do usuário
	 */
	UUID provision(String fullName, String email, String cpf);

}
