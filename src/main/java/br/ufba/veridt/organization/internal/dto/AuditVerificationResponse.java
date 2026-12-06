package br.ufba.veridt.organization.internal.dto;

/**
 * Resultado da verificação da cadeia da organização ativa (AUD-02). Íntegra: {@code valid} verdadeiro e os outros
 * campos nulos; quebrada: a posição ({@code seq}) e o motivo do primeiro elo quebrado.
 */
public record AuditVerificationResponse(boolean valid, Long seq, String reason) {
}
