package br.ufba.veridt.organization.internal.dto;

import java.util.UUID;

/** Organização em que o usuário acabou de entrar; ela passa a aparecer na lista, sem virar a ativa. */
public record AcceptedInvitationResponse(UUID organizationId) {
}
