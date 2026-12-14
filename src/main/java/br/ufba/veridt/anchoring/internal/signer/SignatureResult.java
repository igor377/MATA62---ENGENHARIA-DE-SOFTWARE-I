package br.ufba.veridt.anchoring.internal.signer;

/**
 * @param signature CMS {@code SignedData} destacado, em DER
 * @param certificatesPem certificado do assinante e a cadeia dele, em PEM
 */
public record SignatureResult(byte[] signature, String certificatesPem) {
}
