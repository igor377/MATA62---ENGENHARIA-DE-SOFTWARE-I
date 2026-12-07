package br.ufba.veridt.anchoring.internal.exception;

/**
 * O serviço externo recusou o pedido (por exemplo, versão do software fora do suporte, ANC-06). Tentar de novo logo
 * não adianta: a evidência continua pendente, a recusa vai para a auditoria e a próxima tentativa espera o intervalo
 * máximo.
 */
public class AnchoringRefusedException extends AnchoringUnavailableException {

	public AnchoringRefusedException(String code) {
		super(code);
	}

}
