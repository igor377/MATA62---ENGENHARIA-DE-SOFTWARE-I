package br.ufba.veridt.capture.internal.web;

import java.util.UUID;

import org.springframework.security.core.Authentication;

import br.ufba.veridt.capture.internal.exception.CaptureNotFoundException;

/** IDs das rotas de captura. Um ID que não é UUID canônico responde "não encontrado": o formato não revela nada. */
final class CaptureIds {

	private CaptureIds() {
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
		throw new CaptureNotFoundException();
	}

	/** O nome do principal é o UUID do usuário: capture identifica o membro sem depender de identity. */
	static UUID user(Authentication authentication) {
		return UUID.fromString(authentication.getName());
	}

}
