package br.ufba.veridt.records.internal.service;

import java.util.UUID;

import br.ufba.veridt.records.RecordNotFoundException;

/** Um ID que não é UUID também responde "não encontrado": o formato não revela nada. */
final class RecordIds {

	private RecordIds() {
	}

	static UUID parse(String raw) {
		try {
			UUID id = UUID.fromString(raw);
			if (id.toString().equalsIgnoreCase(raw)) {
				return id;
			}
		}
		catch (IllegalArgumentException ex) {
			// Cai no "não encontrado" abaixo.
		}
		throw new RecordNotFoundException();
	}

}
