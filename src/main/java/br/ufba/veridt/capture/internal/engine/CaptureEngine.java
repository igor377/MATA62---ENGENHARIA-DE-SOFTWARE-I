package br.ufba.veridt.capture.internal.engine;

import java.net.URI;
import java.util.function.Predicate;

/**
 * Motor de captura (CAP-01). Escolhido por {@code veridt.capture.engine}: o real usa o Playwright (CAP-06); o falso,
 * só nos testes, produz imagens e partes determinísticas.
 */
public interface CaptureEngine {

	/**
	 * Abre a página num navegador isolado.
	 *
	 * @param allowRequest consultado em toda requisição do navegador (redirecionamentos, links e subrecursos); o que ele
	 *        recusa não sai
	 * @throws CaptureEngineException se a página não abrir
	 */
	EngineSession open(URI url, Predicate<String> allowRequest);

}
