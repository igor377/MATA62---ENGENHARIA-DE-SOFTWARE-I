package br.ufba.veridt.records.internal.audit;

import br.ufba.veridt.shared.audit.AuditOperation;

/** Operações de registros na auditoria (REC-02). O recurso é sempre o ID do registro. */
public enum RecordsAuditOperation implements AuditOperation {

	REGISTRO_INICIADO,
	ARQUIVO_ANEXADO,
	REGISTRO_CONCLUIDO,
	REGISTRO_INTERROMPIDO,
	EXPORTACAO_ZIP,
	VERIFICACAO_INTEGRIDADE,
	RELATORIO_GERADO,
	EXPORTACAO_RELATORIO

}
