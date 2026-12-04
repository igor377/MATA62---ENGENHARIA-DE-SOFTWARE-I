package br.ufba.veridt.records;

import java.util.UUID;

/** Arquivo anexado, com a posição e o nome definidos pelo servidor. */
public record RecordFileRef(UUID id, int position, String name) {
}
