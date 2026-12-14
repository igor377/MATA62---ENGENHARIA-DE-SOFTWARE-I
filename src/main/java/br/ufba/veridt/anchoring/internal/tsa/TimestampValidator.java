package br.ufba.veridt.anchoring.internal.tsa;

import java.io.IOException;
import java.math.BigInteger;
import java.security.SecureRandom;
import java.util.Collection;

import org.bouncycastle.asn1.cmp.PKIStatus;
import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder;
import org.bouncycastle.operator.jcajce.JcaContentVerifierProviderBuilder;
import org.bouncycastle.tsp.TSPAlgorithms;
import org.bouncycastle.tsp.TSPException;
import org.bouncycastle.tsp.TimeStampRequest;
import org.bouncycastle.tsp.TimeStampRequestGenerator;
import org.bouncycastle.tsp.TimeStampResponse;
import org.bouncycastle.tsp.TimeStampToken;

import br.ufba.veridt.anchoring.internal.crypto.Pem;
import br.ufba.veridt.anchoring.internal.exception.AnchoringUnavailableException;

/**
 * Monta o pedido RFC 3161 e confere a resposta: status concedido, hash e nonce iguais aos do pedido, e assinatura do
 * carimbo válida com o certificado da própria autoridade (que precisa ter o uso {@code timeStamping}). Com um
 * certificado de confiança configurado, o da autoridade precisa ter sido emitido por ele.
 */
final class TimestampValidator {

	private static final SecureRandom RANDOM = new SecureRandom();

	private final X509CertificateHolder trusted;

	TimestampValidator(X509CertificateHolder trusted) {
		this.trusted = trusted;
	}

	static TimeStampRequest request(byte[] sha256) {
		if (sha256 == null || sha256.length != 32) {
			throw new IllegalArgumentException("O carimbo é sobre um SHA-256 (32 bytes)");
		}
		TimeStampRequestGenerator generator = new TimeStampRequestGenerator();
		generator.setCertReq(true);
		return generator.generate(TSPAlgorithms.SHA256, sha256, new BigInteger(64, RANDOM));
	}

	TimestampResult validate(TimeStampRequest request, byte[] responseBytes) {
		TimeStampResponse response;
		try {
			response = new TimeStampResponse(responseBytes);
		}
		catch (TSPException | IOException | RuntimeException ex) {
			throw new AnchoringUnavailableException("CARIMBO_MALFORMADO", ex);
		}
		int status = response.getStatus();
		if (status != PKIStatus.GRANTED && status != PKIStatus.GRANTED_WITH_MODS) {
			throw new AnchoringUnavailableException("CARIMBO_RECUSADO:" + status);
		}
		try {
			response.validate(request);
		}
		catch (TSPException ex) {
			throw new AnchoringUnavailableException("CARIMBO_NAO_CONFERE", ex);
		}
		TimeStampToken token = response.getTimeStampToken();
		Collection<X509CertificateHolder> signers = token.getCertificates().getMatches(token.getSID());
		if (signers.isEmpty()) {
			throw new AnchoringUnavailableException("CARIMBO_SEM_CERTIFICADO");
		}
		X509CertificateHolder signer = signers.iterator().next();
		try {
			token.validate(new JcaSimpleSignerInfoVerifierBuilder().build(signer));
			if (trusted != null && !signer.equals(trusted)
					&& !signer.isSignatureValid(new JcaContentVerifierProviderBuilder().build(trusted))) {
				throw new AnchoringUnavailableException("CARIMBO_DE_AUTORIDADE_NAO_CONFIAVEL");
			}
			return new TimestampResult(token.getEncoded(), token.getTimeStampInfo().getGenTime().toInstant(),
					signer.getSubject().toString(), Pem.write(token.getCertificates().getMatches(null)));
		}
		catch (AnchoringUnavailableException ex) {
			throw ex;
		}
		catch (Exception ex) {
			throw new AnchoringUnavailableException("CARIMBO_ASSINATURA_INVALIDA", ex);
		}
	}

}
