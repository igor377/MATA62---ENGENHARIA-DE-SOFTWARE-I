package br.ufba.veridt.anchoring.internal.tsa;

import java.io.IOException;
import java.io.UncheckedIOException;

/** Pedido RFC 3161 codificado para um hash qualquer, para simular a resposta trocada de uma autoridade. */
public final class TestRequests {

	private TestRequests() {
	}

	public static byte[] forDigest(byte[] sha256) {
		try {
			return TimestampValidator.request(sha256).getEncoded();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
