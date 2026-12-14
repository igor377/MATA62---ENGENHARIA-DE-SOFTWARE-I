package br.ufba.veridt.anchoring.internal.signer;

import java.security.PrivateKey;
import java.util.List;

import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cert.jcajce.JcaCertStore;
import org.bouncycastle.cms.CMSProcessableByteArray;
import org.bouncycastle.cms.CMSSignedDataGenerator;
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder;

import br.ufba.veridt.anchoring.internal.crypto.Pem;

/** Assinatura CMS destacada com uma chave que está nesta JVM (chave local da Veridt ou chave de teste). */
abstract class CmsSigner implements VeridtSigner {

	private final PrivateKey key;
	private final List<X509CertificateHolder> chain;

	CmsSigner(PrivateKey key, List<X509CertificateHolder> chain) {
		this.key = key;
		this.chain = List.copyOf(chain);
	}

	@Override
	public SignatureResult sign(byte[] content) {
		try {
			String algorithm = "EC".equals(key.getAlgorithm()) ? "SHA256withECDSA" : "SHA256withRSA";
			CMSSignedDataGenerator generator = new CMSSignedDataGenerator();
			generator.addSignerInfoGenerator(
					new JcaSignerInfoGeneratorBuilder(new JcaDigestCalculatorProviderBuilder().build())
						.build(new JcaContentSignerBuilder(algorithm).build(key), chain.getFirst()));
			generator.addCertificates(new JcaCertStore(chain));
			byte[] signature = generator.generate(new CMSProcessableByteArray(content), false).getEncoded();
			return new SignatureResult(signature, Pem.write(chain));
		}
		catch (Exception ex) {
			throw new IllegalStateException("Falha ao assinar a declaração", ex);
		}
	}

	/** Certificado do assinante. */
	public X509CertificateHolder certificate() {
		return chain.getFirst();
	}

}
