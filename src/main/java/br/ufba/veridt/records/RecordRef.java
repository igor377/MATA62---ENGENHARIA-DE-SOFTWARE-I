package br.ufba.veridt.records;

import java.util.UUID;

/** Registro criado: o UUID identifica na API, o número só aparece para o usuário (#000127). */
public record RecordRef(UUID id, long number) {
}
