package br.ufba.veridt.anchoring;

import java.util.Objects;
import java.util.UUID;

/** Identifica a coisa ancorada: uma por tipo e referência. */
public record AnchorSubject(AnchorKind kind, UUID referenceId) {

	public AnchorSubject {
		Objects.requireNonNull(kind, "kind");
		Objects.requireNonNull(referenceId, "referenceId");
	}

	public static AnchorSubject record(UUID recordId) {
		return new AnchorSubject(AnchorKind.REGISTRO, recordId);
	}

}
