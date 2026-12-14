package br.ufba.veridt.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import br.ufba.veridt.capture.internal.config.CaptureProperties;
import br.ufba.veridt.capture.internal.engine.CaptureEngineException;
import br.ufba.veridt.capture.internal.engine.EngineSession;
import br.ufba.veridt.capture.internal.engine.InputEvent;
import br.ufba.veridt.capture.internal.engine.PartSink;
import br.ufba.veridt.capture.internal.engine.PlaywrightCaptureEngine;

/**
 * Motor real (CAP-06) contra um servidor local: precisa do Chromium do Playwright (baixado na primeira execução) e,
 * para a gravação, do {@code ffmpeg} no PATH (a imagem Docker tem os dois). Fora do lote padrão:
 * {@code ./mvnw test -Dgroups=navegador -DexcludedGroups= -Dtest=PlaywrightCaptureEngineTests}.
 */
@Tag("navegador")
class PlaywrightCaptureEngineTests {

	private static HttpServer servidor;
	private static String base;
	private static final AtomicInteger bloqueadas = new AtomicInteger();

	private final PlaywrightCaptureEngine engine = new PlaywrightCaptureEngine(new CaptureProperties(
			CaptureProperties.Engine.PLAYWRIGHT, 1, 2, Duration.ofSeconds(4), Duration.ofSeconds(2),
			Duration.ofMinutes(1), Duration.ofSeconds(30), 1, 5, 800, 600, true, List.of(), false));

	/** O servidor local é permitido; o caminho {@code /proibido} faz o papel do endereço interno. */
	private final Predicate<String> permitido = url -> !URI.create(url).getPath().startsWith("/proibido");

	@BeforeAll
	static void subirServidor() throws IOException {
		servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		servidor.createContext("/proibido", troca -> {
			bloqueadas.incrementAndGet();
			responder(troca, 200, "não devia chegar aqui");
		});
		servidor.createContext("/redireciona", troca -> {
			troca.getResponseHeaders().add("Location", "/proibido/metadados");
			troca.sendResponseHeaders(302, -1);
			troca.close();
		});
		servidor.createContext("/outra", troca -> responder(troca, 200, "<h1>Outra página</h1>"));
		servidor.createContext("/", troca -> responder(troca, 200, """
				<!doctype html><html><body style="height:3000px">
				<h1 id="relogio">--</h1><img src="/proibido/imagem.png"><img src="/redireciona">
				<script>setInterval(()=>document.getElementById('relogio').textContent=Date.now(),100)</script>
				</body></html>"""));
		servidor.start();
		base = "http://127.0.0.1:" + servidor.getAddress().getPort();
	}

	@AfterAll
	static void pararServidor() {
		servidor.stop(0);
	}

	@Test
	void screenshotDaPaginaInteiraSemDeixarSairARequisicaoRecusada() {
		bloqueadas.set(0);
		try (EngineSession sessao = engine.open(URI.create(base + "/"), permitido)) {
			byte[] png = sessao.screenshot();

			assertThat(png).startsWith(0x89, 'P', 'N', 'G');
			assertThat(sessao.currentUrl()).isEqualTo(base + "/");
		}
		assertThat(bloqueadas).hasValue(0);
	}

	@Test
	void redirecionamentoParaEnderecoRecusadoNaoAbre() {
		bloqueadas.set(0);

		assertThatThrownBy(() -> engine.open(URI.create(base + "/redireciona"), permitido))
			.isInstanceOf(CaptureEngineException.class);
		assertThat(bloqueadas).hasValue(0);
	}

	@Test
	void navegacaoPedidaAoVivoMudaAPagina() {
		try (EngineSession sessao = engine.open(URI.create(base + "/"), permitido)) {
			sessao.dispatch(new InputEvent.Navigate(base + "/outra"));

			await().atMost(Duration.ofSeconds(20)).until(() -> sessao.currentUrl().endsWith("/outra"));
		}
	}

	@Test
	void gravaPartesMpegTsQueTocamSozinhas() throws Exception {
		Assumptions.assumeTrue(temFfmpeg(), "ffmpeg fora do PATH");
		List<byte[]> partes = new CopyOnWriteArrayList<>();
		PartSink sink = new PartSink() {

			@Override
			public boolean beforePart(int index) {
				return true;
			}

			@Override
			public void partClosed(int index, Path file, String pageUrl, Instant startedAt, Instant endedAt) {
				try {
					partes.add(Files.readAllBytes(file));
				}
				catch (IOException ex) {
					throw new IllegalStateException(ex);
				}
			}

			@Override
			public void failed(Exception error) {
				throw new AssertionError(error);
			}

		};
		try (EngineSession sessao = engine.open(URI.create(base + "/"), permitido)) {
			List<byte[]> quadros = new CopyOnWriteArrayList<>();
			sessao.onFrame(quadros::add);
			sessao.startRecording(sink);
			await().atMost(Duration.ofSeconds(30)).until(() -> partes.size() >= 2);
			sessao.stopRecording();

			assertThat(quadros).isNotEmpty();
		}
		assertThat(partes).hasSizeGreaterThanOrEqualTo(3);
		// Todo pacote MPEG-TS começa com o byte de sincronia 0x47.
		assertThat(partes).allSatisfy(parte -> assertThat(parte[0]).isEqualTo((byte) 0x47));
	}

	private static boolean temFfmpeg() {
		try {
			return new ProcessBuilder("ffmpeg", "-version").redirectErrorStream(true)
				.redirectOutput(ProcessBuilder.Redirect.DISCARD)
				.start()
				.waitFor() == 0;
		}
		catch (IOException | InterruptedException ex) {
			return false;
		}
	}

	private static void responder(HttpExchange troca, int status, String html) throws IOException {
		byte[] corpo = html.getBytes(StandardCharsets.UTF_8);
		troca.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
		troca.sendResponseHeaders(status, corpo.length);
		try (OutputStream saida = troca.getResponseBody()) {
			saida.write(corpo);
		}
	}

}
