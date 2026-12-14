package br.ufba.veridt.identity.internal.event;

import java.util.UUID;

/** O acesso do usuário mudou (papel trocado ou removido de uma organização): as sessões dele acabam. Evento interno. */
public record AccessRevoked(UUID userId) {
}
