package br.ufba.veridt.organization.internal.audit;

import br.ufba.veridt.shared.audit.AuditOperation;

/** Operações de organização registradas na auditoria. */
public enum OrganizationAuditOperation implements AuditOperation {

	ORGANIZACAO_PESSOAL_CRIADA,
	TROCA_ORGANIZACAO_ATIVA,
	INSTALACAO_CONFIGURADA,
	CONVITE_ENVIADO,
	CONVITE_REVOGADO,
	CONVITE_ACEITO,
	PAPEL_ALTERADO,
	MEMBRO_REMOVIDO,
	ORGANIZACAO_CRIADA,
	VERIFICACAO_AUDITORIA,
	EXPORTACAO_AUDITORIA

}
