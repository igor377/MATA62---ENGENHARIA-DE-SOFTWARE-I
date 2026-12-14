package br.ufba.veridt.records;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Lê as entradas de um ZIP exportado, na ordem em que foram escritas. */
public final class Zips {

	private Zips() {
	}

	public static Map<String, byte[]> entradas(byte[] zip) throws IOException {
		Map<String, byte[]> entradas = new LinkedHashMap<>();
		try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
			ZipEntry entrada;
			while ((entrada = input.getNextEntry()) != null) {
				entradas.put(entrada.getName(), input.readAllBytes());
			}
		}
		return entradas;
	}

}
