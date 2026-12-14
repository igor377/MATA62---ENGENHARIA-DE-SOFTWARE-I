package br.ufba.veridt.identity.internal.event;

import java.util.UUID;

/**
 * O usuário alterou o próprio perfil. Evento interno do módulo.
 *
 * @param currentSessionId sessão de quem alterou, que já recebe a cópia nova do responsável na própria requisição
 */
public record ProfileChanged(UUID userId, String currentSessionId) {
}
