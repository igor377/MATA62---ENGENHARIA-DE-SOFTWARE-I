package br.ufba.veridt.organization.internal.service;

import java.util.Optional;
import java.util.UUID;

/** IDs recebidos como texto: só a forma canônica vale, e o resto responde como um ID inexistente (404). */
final class Ids {

	private Ids() {
	}

	static Optional<UUID> canonical(String raw) {
		if (raw == null) {
			return Optional.empty();
		}
		try {
			UUID id = UUID.fromString(raw);
			return id.toString().equalsIgnoreCase(raw) ? Optional.of(id) : Optional.empty();
		}
		catch (IllegalArgumentException ex) {
			return Optional.empty();
		}
	}

}
