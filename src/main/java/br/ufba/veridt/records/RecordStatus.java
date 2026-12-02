package br.ufba.veridt.records;

/** Situação do registro. Sai de {@code EM_ANDAMENTO} uma única vez, e o estado final não muda mais. */
public enum RecordStatus {

	EM_ANDAMENTO,
	CONCLUIDO,
	/** A captura parou antes de concluir (queda ou erro): as partes já salvas continuam acessíveis. */
	INTERROMPIDO

}
