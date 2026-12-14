package br.ufba.veridt.anchoring.internal.tsa;

import java.io.IOException;
import java.math.BigInteger;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.bouncycastle.asn1.ASN1ObjectIdentifier;
import org.bouncycastle.asn1.oiw.OIWObjectIdentifiers;
import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cert.jcajce.JcaCertStore;
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoGeneratorBuilder;
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder;
import org.bouncycastle.tsp.TSPAlgorithms;
import org.bouncycastle.tsp.TimeStampRequest;
import org.bouncycastle.tsp.TimeStampResponseGenerator;
import org.bouncycastle.tsp.TimeStampTokenGenerator;

import br.ufba.veridt.anchoring.internal.crypto.SelfSigned;

/**
 * Autoridade de carimbo em memória (P18: implementação falsa). Gera carimbos RFC 3161 de verdade, com uma chave criada
 * na subida, então a validação é a mesma da TSA real. Não vale como prova: o modo dedicado recusa subir com ela.
 */
public class LocalTimestampAuthority implements TimestampAuthority {

	/** Política de carimbo só desta implementação (arco de identificadores de teste). */
	private static final ASN1ObjectIdentifier POLICY = new ASN1ObjectIdentifier("1.3.6.1.4.1.55555.1.1");

	private final SelfSigned identity = SelfSigned.create("Autoridade de carimbo de teste", KeyPurposeId.id_kp_timeStamping);
	private final AtomicLong serial = new AtomicLong();
	private final TimestampValidator validator = new TimestampValidator(identity.certificate());

	public X509CertificateHolder certificate() {
		return identity.certificate();
	}

	@Override
	public TimestampResult timestamp(byte[] sha256) {
		TimeStampRequest request = TimestampValidator.request(sha256);
		try {
			return validator.validate(request, respond(request.getEncoded()));
		}
		catch (IOException ex) {
			throw new IllegalStateException("Pedido de carimbo não codificado", ex);
		}
	}

	/** Resposta RFC 3161 a um pedido codificado; usada também pelos testes como servidor de carimbo. */
	public byte[] respond(byte[] encodedRequest) {
		try {
			TimeStampTokenGenerator tokens = new TimeStampTokenGenerator(
					new JcaSimpleSignerInfoGeneratorBuilder().build("SHA256withRSA", identity.keys().getPrivate(),
							new org.bouncycastle.cert.jcajce.JcaX509CertificateConverter()
								.getCertificate(identity.certificate())),
					new JcaDigestCalculatorProviderBuilder().build()
						.get(new AlgorithmIdentifier(OIWObjectIdentifiers.idSHA1)),
					POLICY);
			tokens.addCertificates(new JcaCertStore(List.of(identity.certificate())));
			return new TimeStampResponseGenerator(tokens, TSPAlgorithms.ALLOWED)
				.generate(new TimeStampRequest(encodedRequest), BigInteger.valueOf(serial.incrementAndGet()), new Date())
				.getEncoded();
		}
		catch (IOException ex) {
			throw new IllegalArgumentException("Pedido de carimbo inválido", ex);
		}
		catch (Exception ex) {
			throw new IllegalStateException("A autoridade de teste não gerou o carimbo", ex);
		}
	}

}
