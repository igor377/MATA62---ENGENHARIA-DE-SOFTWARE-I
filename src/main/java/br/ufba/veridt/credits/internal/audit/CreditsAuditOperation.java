package br.ufba.veridt.credits.internal.audit;

import br.ufba.veridt.shared.audit.AuditOperation;

/**
 * Operações de créditos registradas na auditoria (CRE-08). O recurso é o ID do pedido ou, na concessão por contrato, o
 * ID da concessão.
 */
public enum CreditsAuditOperation implements AuditOperation {

	PEDIDO_CRIADO,
	PAGAMENTO_APROVADO,
	PAGAMENTO_RECUSADO,
	CREDITOS_CONCEDIDOS,
	/** Pedido vencido sem pagamento (CRE-06). */
	PEDIDO_EXPIRADO,
	/** O provedor confirmou o pagamento de um pedido que já tinha expirado: os créditos são concedidos. */
	PAGAMENTO_APOS_EXPIRAR,
	/** Notificação do provedor recusada (assinatura inválida) ou sem pedido conhecido (CRE-05). */
	NOTIFICACAO_PAGAMENTO,
	/** Créditos concedidos pelo administrador na instalação com contrato (IMP-02). */
	CREDITOS_CONCEDIDOS_CONTRATO,
	/** Dados de faturamento de pedidos antigos apagados pela retenção (PRIV-01); o detalhe é a quantidade. */
	ANONIMIZACAO_FATURAMENTO

}
