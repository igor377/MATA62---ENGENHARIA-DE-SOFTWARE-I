package br.ufba.veridt.records;

import java.util.UUID;

/**
 * Registro criado: o UUID identifica na API, o número só aparece para o usuário (#000127). {@code storagePrefix} é onde
 * quem captura grava os arquivos do registro ({@code organizacoes/<org>/registros/<id>/}): o {@code attach} recusa
 * chave fora da organização (TEN-05).
 */
public record RecordRef(UUID id, long number, String storagePrefix) {
}
