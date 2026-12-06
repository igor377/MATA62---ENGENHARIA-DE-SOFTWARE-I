package br.ufba.veridt.capture.internal.audit;

import br.ufba.veridt.shared.audit.AuditOperation;

/** Operações de captura na auditoria, no fluxo da organização da captura ({@code recurso_id} = sessão). */
public enum CaptureAuditOperation implements AuditOperation {
	CAPTURA_INICIADA,
	CAPTURA_CONCLUIDA,
	CAPTURA_INTERROMPIDA,
	CREDITO_ESTORNADO
}
