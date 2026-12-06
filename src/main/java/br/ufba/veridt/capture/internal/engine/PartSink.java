package br.ufba.veridt.capture.internal.engine;

import java.nio.file.Path;
import java.time.Instant;

/**
 * Quem recebe as partes da gravação (CAP-04). O motor chama estes métodos numa thread própria, uma parte por vez e em
 * ordem. O motor pode pedir a parte seguinte antes de entregar a anterior, para não deixar buraco no vídeo:
 * {@code beforePart(1)}, {@code beforePart(2)}, {@code partClosed(1)}, ... As partes são entregues em ordem.
 */
public interface PartSink {

	/**
	 * Antes de começar a parte (a partir de 1). Devolver {@code false} encerra a gravação sem abrir a parte: é onde a
	 * cobrança do bloco seguinte recusa por falta de saldo.
	 */
	boolean beforePart(int index);

	/** Parte fechada e completa em {@code file} (MPEG-TS), que o motor apaga depois que este método retorna. */
	void partClosed(int index, Path file, String pageUrl, Instant startedAt, Instant endedAt);

	/** O motor parou por erro; nenhuma parte nova virá. */
	void failed(Exception error);

}
