package br.ufba.veridt.anchoring.internal.signer;

import java.util.List;

import org.bouncycastle.asn1.x509.KeyPurposeId;

import br.ufba.veridt.anchoring.internal.crypto.SelfSigned;

/**
 * Assinatura falsa (P17): chave gerada na subida, perdida ao desligar. A assinatura é CMS de verdade, mas não prova
 * nada; o modo dedicado recusa subir com ela.
 */
public class EphemeralSigner extends CmsSigner {

	public EphemeralSigner() {
		this(SelfSigned.create("Assinatura Veridt de teste", KeyPurposeId.id_kp_codeSigning));
	}

	private EphemeralSigner(SelfSigned identity) {
		super(identity.keys().getPrivate(), List.of(identity.certificate()));
	}

}
