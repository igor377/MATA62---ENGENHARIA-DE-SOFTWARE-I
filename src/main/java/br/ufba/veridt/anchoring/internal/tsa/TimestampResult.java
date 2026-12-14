package br.ufba.veridt.anchoring.internal.tsa;

import java.time.Instant;

/**
 * Carimbo do tempo validado.
 *
 * @param token o {@code TimeStampToken} (CMS, DER), verificável com {@code openssl ts -verify -token_in}
 * @param time o momento atestado pela autoridade
 * @param authority nome (sujeito do certificado) da autoridade
 * @param certificatesPem certificados da autoridade que vieram com o carimbo, em PEM (P18: guardados com a evidência)
 */
public record TimestampResult(byte[] token, Instant time, String authority, String certificatesPem) {
}
