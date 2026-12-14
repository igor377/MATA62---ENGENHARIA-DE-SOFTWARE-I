package br.ufba.veridt.records.internal.exception;

import br.ufba.veridt.shared.error.exception.ConflictException;

/** O relatório só existe depois da ancoragem do registro (REC-04, ADR-0005 item 7). */
public class ReportPendingException extends ConflictException {

	public ReportPendingException() {
		super("RELATORIO_PENDENTE", "O relatório fica disponível quando o registro for ancorado.");
	}

}
