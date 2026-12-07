package br.ufba.veridt.anchoring.internal.audit;

import br.ufba.veridt.shared.audit.AuditOperation;

/** Operações da ancoragem na auditoria. */
public enum AnchoringAuditOperation implements AuditOperation {
	/** Carimbo e assinatura gravados ({@code recurso_id} = referência ancorada). */
	EVIDENCIA_ANCORADA,
	/** O serviço externo recusou (ex.: {@code VERSAO_NAO_SUPORTADA}); a evidência segue pendente. */
	ANCORAGEM_RECUSADA,
	/** Cabeça ancorada da cadeia de auditoria que não bate mais com a linha ({@code ANCORAGEM_DIVERGE}). */
	VERIFICACAO_AUDITORIA
}
