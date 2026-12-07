package br.ufba.veridt.anchoring;

import java.time.Instant;

/**
 * Estado e provas de uma ancoragem. Com {@link AnchorState#PENDENTE}, só {@code manifest}, {@code sha256} e
 * {@code requestedAt} estão preenchidos.
 *
 * @param manifest bytes exatos do manifesto cujo SHA-256 foi carimbado ({@code manifesto-evidencia.json})
 * @param sha256 SHA-256 do manifesto, em hexadecimal
 * @param timestampToken carimbo do tempo RFC 3161 ({@code TimeStampToken}, DER)
 * @param timestampedAt momento atestado pela autoridade de carimbo
 * @param timestampAuthority nome da autoridade de carimbo
 * @param timestampCertificatesPem certificados da autoridade de carimbo
 * @param declaration bytes exatos da declaração assinada pela Veridt
 * @param signature assinatura CMS destacada da declaração (DER)
 * @param signerCertificatesPem certificado da Veridt e cadeia
 */
public record AnchorProof(AnchorSubject subject, AnchorState state, byte[] manifest, String sha256,
		Instant requestedAt, Instant anchoredAt, byte[] timestampToken, Instant timestampedAt, String timestampAuthority,
		String timestampCertificatesPem, byte[] declaration, byte[] signature, String signerCertificatesPem) {

	public boolean anchored() {
		return state == AnchorState.ANCORADA;
	}

}
