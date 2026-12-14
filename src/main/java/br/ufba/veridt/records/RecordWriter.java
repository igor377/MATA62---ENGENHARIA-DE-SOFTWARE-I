package br.ufba.veridt.records;

import java.util.UUID;

import jakarta.validation.Valid;

/**
 * Escrita de registros, usada por {@code capture}. Cada operação participa da transação de quem chama e vai para a
 * auditoria. Registro concluído ou interrompido não recebe arquivos, e nada do que foi anexado muda depois: o banco
 * também garante isso, com triggers.
 */
public interface RecordWriter {

	/**
	 * Inicia um registro da organização, feito pelo membro {@code userId}.
	 */
	RecordRef start(UUID organizationId, UUID userId, @Valid NewRecord record);

	/**
	 * Anexa um arquivo já gravado no storage. A posição é a próxima livre no registro.
	 *
	 * @throws RecordNotFoundException se o registro não existir
	 * @throws RecordClosedException se o registro não estiver em andamento
	 * @throws RecordFileOutsideOrganizationException se a chave não tiver o prefixo da organização do registro
	 * @throws RecordFileMismatchException se o arquivo não existir no storage ou tiver outro tamanho ou hash
	 * @throws RecordFileAlreadyAttachedException se o arquivo já estiver anexado a um registro
	 */
	RecordFileRef attach(UUID recordId, @Valid NewRecordFile file);

	/** Conclui o registro. Concluir de novo não tem efeito; concluir um registro interrompido é recusado. */
	void complete(UUID recordId);

	/** Interrompe o registro, mantendo os arquivos. Interromper de novo não tem efeito; um concluído é recusado. */
	void interrupt(UUID recordId);

}
