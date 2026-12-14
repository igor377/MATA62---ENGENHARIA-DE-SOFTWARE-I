package br.ufba.veridt.capture.internal.engine;

import java.net.URI;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;

import com.microsoft.playwright.Playwright;

import br.ufba.veridt.capture.internal.config.CaptureProperties;

/**
 * Motor real (CAP-06, P2): Chromium headless do Playwright para Java, um navegador por captura. Toda requisição do
 * navegador passa pelo filtro de SSRF; a tela é gravada pelo screencast do CDP em partes MPEG-TS pelo {@code ffmpeg}
 * (SPK-01). Precisa do Chromium do Playwright e do {@code ffmpeg} instalados (a imagem Docker já traz).
 */
public class PlaywrightCaptureEngine implements CaptureEngine, SmartInitializingSingleton {

	private static final Logger log = LoggerFactory.getLogger(PlaywrightCaptureEngine.class);

	private final CaptureProperties properties;
	private final AtomicInteger sessions = new AtomicInteger();

	public PlaywrightCaptureEngine(CaptureProperties properties) {
		this.properties = properties;
	}

	/** Extrai o driver em segundo plano ({@code veridt.capture.warm-up}); a subida não espera. */
	@Override
	public void afterSingletonsInstantiated() {
		if (!properties.warmUp()) {
			return;
		}
		Thread.ofPlatform().name("playwright-aquecimento").daemon().start(() -> {
			long start = System.nanoTime();
			try (Playwright playwright = Playwright
				.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")))) {
				log.info("Driver do Playwright pronto em {} ms", (System.nanoTime() - start) / 1_000_000);
			}
			catch (RuntimeException ex) {
				log.warn("Driver do Playwright não ficou pronto na subida; a primeira captura tenta de novo", ex);
			}
		});
	}

	@Override
	public EngineSession open(URI url, Predicate<String> allowRequest) {
		PlaywrightSession session = new PlaywrightSession("navegador-" + sessions.incrementAndGet(), url,
				allowRequest, properties);
		session.awaitOpen();
		return session;
	}

}
