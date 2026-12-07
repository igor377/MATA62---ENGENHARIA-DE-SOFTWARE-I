package br.ufba.veridt.anchoring.internal.tsa;

/** Autoridade de carimbo do tempo (RFC 3161, ANC-01). Só o hash sai da instalação. */
public interface TimestampAuthority {

	/**
	 * Carimba o hash e devolve o carimbo já validado contra ele.
	 *
	 * @param sha256 os 32 bytes do SHA-256 do que se carimba
	 * @throws br.ufba.veridt.anchoring.internal.exception.AnchoringUnavailableException se a autoridade não responder
	 *         ou responder algo inválido
	 */
	TimestampResult timestamp(byte[] sha256);

}
