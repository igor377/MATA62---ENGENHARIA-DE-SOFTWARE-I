package br.ufba.veridt.anchoring;

import java.util.Optional;
import java.util.UUID;

/**
 * Ancoragem externa (ADR-0005). Pedir não chama serviço nenhum: grava a ancoragem como pendente na transação de quem
 * pede, e o carimbo e a assinatura acontecem depois, fora dela. Assim a captura nunca falha por indisponibilidade dos
 * serviços externos (item 7).
 */
public interface EvidenceAnchoring {

	/**
	 * Pede a ancoragem do conteúdo, que entra no manifesto junto com a instalação, a versão do software e a
	 * organização. Idempotente: pedir de novo o mesmo assunto não muda o que já foi pedido.
	 *
	 * @param organizationId organização dona (a do contexto atual)
	 * @param content dados da evidência, serializados em JSON no manifesto; precisa ter ordem de campos estável
	 */
	void request(UUID organizationId, AnchorSubject subject, Object content);

	/** Estado e provas, na organização atual. */
	Optional<AnchorProof> find(AnchorSubject subject);

}
