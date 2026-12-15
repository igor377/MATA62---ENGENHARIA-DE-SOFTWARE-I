package br.ufba.veridt.identity.internal.audit;

import br.ufba.veridt.shared.audit.AuditOperation;

/** Operações de identidade registradas na auditoria (ID-07 e ID-08). */
public enum IdentityAuditOperation implements AuditOperation {

	CADASTRO,
	CADASTRO_POR_CONVITE,
	LOGIN,
	LOGOUT,
	REDEFINICAO_SENHA,
	CONFIRMACAO_EMAIL,
	EXCLUSAO_CONTA_NAO_CONFIRMADA,
	ADMINISTRADOR_PROVISIONADO,
	ALTERACAO_PERFIL,
	ALTERACAO_SENHA,
	ALTERACAO_INSCRICOES_OAB

}
