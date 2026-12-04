package br.ufba.veridt.records.internal.service;

import java.io.IOException;
import java.io.OutputStream;

/** Destino do ZIP. Só é aberto depois da verificação de integridade, então nada é enviado se ela falhar. */
@FunctionalInterface
public interface ExportTarget {

	OutputStream open(String fileName) throws IOException;

}
