package br.ufba.veridt.anchoring;

import java.util.UUID;

/**
 * Evento publicado quando uma ancoragem conclui (carimbo e assinatura gravados). {@code organizationId} é nulo para o
 * fluxo de auditoria da instalação.
 */
public record EvidenceAnchored(UUID organizationId, AnchorSubject subject) {
}
