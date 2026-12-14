package br.ufba.veridt.anchoring.internal.signer;

import java.util.Collection;

import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cms.CMSProcessableByteArray;
import org.bouncycastle.cms.CMSSignedData;
import org.bouncycastle.cms.SignerInformation;
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder;

/** Confere uma assinatura CMS destacada sobre o conteúdo e devolve o certificado do assinante. */
public final class CmsVerification {

	private CmsVerification() {
	}

	/**
	 * @throws IllegalArgumentException se a assinatura não for sobre esse conteúdo ou não fechar com o certificado
	 */
	public static X509CertificateHolder verify(byte[] content, byte[] signature) {
		try {
			CMSSignedData data = new CMSSignedData(new CMSProcessableByteArray(content), signature);
			Collection<SignerInformation> signers = data.getSignerInfos().getSigners();
			if (signers.size() != 1) {
				throw new IllegalArgumentException("A assinatura precisa ter um único assinante");
			}
			SignerInformation signer = signers.iterator().next();
			@SuppressWarnings("unchecked")
			Collection<X509CertificateHolder> certificates = data.getCertificates().getMatches(signer.getSID());
			if (certificates.isEmpty()) {
				throw new IllegalArgumentException("A assinatura não traz o certificado do assinante");
			}
			X509CertificateHolder certificate = certificates.iterator().next();
			if (!signer.verify(new JcaSimpleSignerInfoVerifierBuilder().build(certificate))) {
				throw new IllegalArgumentException("A assinatura não confere com o conteúdo");
			}
			return certificate;
		}
		catch (IllegalArgumentException ex) {
			throw ex;
		}
		catch (Exception ex) {
			throw new IllegalArgumentException("Assinatura inválida", ex);
		}
	}

}
