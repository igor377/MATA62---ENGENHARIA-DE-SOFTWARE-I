package br.ufba.veridt.anchoring.internal.signer;

/**
 * Assinatura da Veridt sobre a declaração da evidência (ANC-02, ADR-0005 item 2). A chave nunca deveria estar numa
 * instalação operada por terceiros: no modo dedicado só o serviço remoto é aceito (P17).
 */
public interface VeridtSigner {

	/**
	 * @param content bytes exatos da declaração
	 * @return CMS {@code SignedData} destacado (sem o conteúdo), verificável com {@code openssl cms -verify}
	 * @throws br.ufba.veridt.anchoring.internal.exception.AnchoringUnavailableException serviço fora do ar
	 * @throws br.ufba.veridt.anchoring.internal.exception.AnchoringRefusedException pedido recusado (ex.: versão)
	 */
	SignatureResult sign(byte[] content);

}
