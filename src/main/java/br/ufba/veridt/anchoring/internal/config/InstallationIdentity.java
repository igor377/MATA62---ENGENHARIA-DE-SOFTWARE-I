package br.ufba.veridt.anchoring.internal.config;

/**
 * Quem pede a ancoragem: entra em todo manifesto e em toda declaração assinada (ADR-0005, itens 2 e 6; ANC-06).
 *
 * @param id identificação da instalação emitida pela Veridt
 * @param certificateSha256 SHA-256 do certificado da instalação (PEM), ou nulo se não configurado
 * @param softwareVersion versão do artefato ({@code build-info}), que o serviço de assinatura confere
 */
public record InstallationIdentity(String id, String certificateSha256, String softwareVersion) {
}
