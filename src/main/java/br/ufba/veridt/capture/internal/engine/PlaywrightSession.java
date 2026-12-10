package br.ufba.veridt.capture.internal.engine;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.CDPSession;
import com.microsoft.playwright.Dialog;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.ServiceWorkerPolicy;
import com.microsoft.playwright.options.WaitUntilState;

import br.ufba.veridt.capture.internal.config.CaptureProperties;

/**
 * Uma página num navegador próprio. O Playwright para Java não é thread-safe e só entrega eventos (quadros do
 * screencast, navegação) dentro de chamadas a ele, então uma thread dona faz tudo: executa os comandos da fila e, sem
 * comando, espera um pouco na página para os eventos chegarem.
 */
final class PlaywrightSession implements EngineSession {

	private static final Logger log = LoggerFactory.getLogger(PlaywrightSession.class);

	private static final long PUMP_MILLIS = 40;
	private static final Duration BROWSER_START = Duration.ofSeconds(60);
	private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(120);
	private static final Duration STOP_TIMEOUT = Duration.ofSeconds(150);
	private static final int MAX_TEXT = 1000;
	private static final Set<String> KEYS = Set.of("Enter", "Tab", "Backspace", "Delete", "Escape", "ArrowUp",
			"ArrowDown", "ArrowLeft", "ArrowRight", "PageUp", "PageDown", "Home", "End");

	private final String name;
	private final URI url;
	private final Predicate<String> allowRequest;
	private final CaptureProperties properties;
	private final BlockingQueue<Runnable> commands = new LinkedBlockingQueue<>();
	private final CompletableFuture<Void> opened = new CompletableFuture<>();
	private final AtomicReference<byte[]> latestFrame = new AtomicReference<>();
	private final List<Consumer<byte[]>> frameListeners = new CopyOnWriteArrayList<>();
	private final Thread owner;
	private final Path workDir;
	private volatile boolean running = true;
	private volatile Exception broken;
	private volatile String currentUrl;
	private volatile PartRecorder recorder;

	// Só a thread dona usa.
	private Page page;
	private CDPSession cdp;
	private boolean screencasting;

	PlaywrightSession(String name, URI url, Predicate<String> allowRequest, CaptureProperties properties) {
		this.name = name;
		this.url = url;
		this.allowRequest = allowRequest;
		this.properties = properties;
		this.currentUrl = url.toString();
		try {
			this.workDir = Files.createTempDirectory("veridt-captura-");
		}
		catch (IOException ex) {
			throw new CaptureEngineException("Sem pasta temporária para a captura", ex);
		}
		this.owner = Thread.ofPlatform().name(name).daemon().start(this::run);
	}

	void awaitOpen() {
		try {
			opened.get(BROWSER_START.plus(properties.pageLoadTimeout()).toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			close();
			throw new CaptureEngineException("Interrompido ao abrir a página", ex);
		}
		catch (Exception ex) {
			close();
			throw new CaptureEngineException("A página não abriu", ex.getCause() != null ? ex.getCause() : ex);
		}
	}

	@Override
	public String currentUrl() {
		return currentUrl;
	}

	@Override
	public byte[] screenshot() {
		Duration timeout = properties.pageLoadTimeout().multipliedBy(2);
		return call(() -> page.screenshot(new Page.ScreenshotOptions().setFullPage(true)
			.setTimeout(timeout.toMillis())), timeout.plusSeconds(10));
	}

	@Override
	public void startRecording(PartSink sink) {
		call(() -> {
			startScreencast();
			return null;
		}, COMMAND_TIMEOUT);
		PartRecorder started = new PartRecorder(name, sink, latestFrame::get, this::currentUrl, workDir,
				properties.frameRate(), properties.partDuration());
		recorder = started;
		started.start();
	}

	@Override
	public void stopRecording() {
		PartRecorder current = recorder;
		if (current == null) {
			return;
		}
		current.stop(STOP_TIMEOUT);
		recorder = null;
		current.close();
		if (broken == null && owner.isAlive()) {
			commands.add(this::stopScreencast);
		}
	}

	@Override
	public void dispatch(InputEvent event) {
		if (!running || broken != null) {
			return;
		}
		commands.add(() -> {
			try {
				apply(event);
			}
			catch (RuntimeException ex) {
				// Ação inválida do usuário (posição, tecla, endereço recusado) não encerra a captura.
				log.debug("Ação ignorada na captura ({})", ex.getClass().getSimpleName());
			}
		});
	}

	@Override
	public AutoCloseable onFrame(Consumer<byte[]> listener) {
		frameListeners.add(listener);
		byte[] last = latestFrame.get();
		if (last != null) {
			listener.accept(last);
		}
		return () -> frameListeners.remove(listener);
	}

	@Override
	public void close() {
		PartRecorder current = recorder;
		recorder = null;
		if (current != null) {
			current.close();
		}
		running = false;
		frameListeners.clear();
		try {
			owner.join(Duration.ofSeconds(30));
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
		deleteWorkDir();
	}

	private void run() {
		try (Playwright playwright = Playwright.create()) {
			Browser browser = playwright.chromium()
				.launch(new BrowserType.LaunchOptions().setHeadless(true)
					// WebRTC não passa pela interceptação: sem UDP fora de proxy, a página não sonda a rede interna.
					.setArgs(List.of("--force-webrtc-ip-handling-policy=disable_non_proxied_udp")));
			browser.onDisconnected(b -> fail(new CaptureEngineException("O navegador fechou")));
			BrowserContext context = browser.newContext(new Browser.NewContextOptions()
				.setViewportSize(properties.viewportWidth(), properties.viewportHeight())
				.setAcceptDownloads(false)
				// Service workers fazem requisições fora da interceptação.
				.setServiceWorkers(ServiceWorkerPolicy.BLOCK));
			guardRequests(context);
			page = context.newPage();
			page.setDefaultTimeout(properties.pageLoadTimeout().toMillis());
			page.onDialog(Dialog::dismiss);
			page.onCrash(p -> fail(new CaptureEngineException("A página travou")));
			page.onFrameNavigated(frame -> {
				if (frame == page.mainFrame()) {
					currentUrl = frame.url();
				}
			});
			// Nova aba ou janela: a captura tem uma página só, então segue o endereço nela.
			page.onPopup(popup -> commands.add(() -> followPopup(popup)));
			cdp = context.newCDPSession(page);
			cdp.on("Page.screencastFrame", this::onScreencastFrame);
			guardRedirects();
			page.navigate(url.toString(), new Page.NavigateOptions().setTimeout(properties.pageLoadTimeout().toMillis()));
			currentUrl = page.url();
			opened.complete(null);
			loop();
		}
		catch (RuntimeException ex) {
			if (!opened.isDone()) {
				opened.completeExceptionally(ex);
			}
			else if (running) {
				fail(ex);
			}
		}
		finally {
			running = false;
			Runnable pending;
			while ((pending = commands.poll()) != null) {
				if (pending instanceof Command<?> command) {
					command.result.completeExceptionally(new CaptureEngineException("Sessão fechada"));
				}
			}
		}
	}

	private void loop() {
		while (running) {
			Runnable command = commands.poll();
			if (command != null) {
				command.run();
			}
			else {
				page.waitForTimeout(PUMP_MILLIS);
			}
		}
	}

	private void guardRequests(BrowserContext context) {
		context.route("**/*", route -> {
			if (allowRequest.test(route.request().url())) {
				route.resume();
			}
			else {
				route.abort("blockedbyclient");
			}
		});
		context.routeWebSocket(Pattern.compile(".*"), socket -> {
			if (allowRequest.test(socket.url().replaceFirst("^ws", "http"))) {
				socket.connectToServer();
			}
			else {
				socket.close();
			}
		});
	}

	/**
	 * A interceptação do Playwright só vê o primeiro endereço de uma requisição: o navegador segue os redirecionamentos
	 * sem passar por ela. Por isso cada resposta também é pausada pelo CDP, e o destino é conferido antes de seguir.
	 */
	private void guardRedirects() {
		cdp.on("Fetch.requestPaused", this::onResponsePaused);
		JsonObject pattern = new JsonObject();
		pattern.addProperty("urlPattern", "*");
		pattern.addProperty("requestStage", "Response");
		JsonArray patterns = new JsonArray();
		patterns.add(pattern);
		JsonObject options = new JsonObject();
		options.add("patterns", patterns);
		cdp.send("Fetch.enable", options);
	}

	private void onResponsePaused(JsonObject event) {
		JsonObject answer = new JsonObject();
		answer.add("requestId", event.get("requestId"));
		try {
			if (redirectsToRefusedAddress(event)) {
				answer.addProperty("errorReason", "BlockedByClient");
				cdp.send("Fetch.failRequest", answer);
			}
			else {
				cdp.send("Fetch.continueRequest", answer);
			}
		}
		catch (RuntimeException ex) {
			// A página desistiu da requisição enquanto ela estava pausada.
			log.debug("Resposta pausada não foi liberada ({})", ex.getClass().getSimpleName());
		}
	}

	private boolean redirectsToRefusedAddress(JsonObject event) {
		if (!event.has("responseStatusCode") || event.get("responseStatusCode").getAsInt() / 100 != 3) {
			return false;
		}
		String requested = event.getAsJsonObject("request").get("url").getAsString();
		for (JsonElement element : event.getAsJsonArray("responseHeaders")) {
			JsonObject header = element.getAsJsonObject();
			if ("location".equalsIgnoreCase(header.get("name").getAsString())) {
				try {
					return !allowRequest.test(URI.create(requested).resolve(header.get("value").getAsString()).toString());
				}
				catch (IllegalArgumentException ex) {
					// Destino que não dá para conferir não é seguido.
					return true;
				}
			}
		}
		return false;
	}

	private void onScreencastFrame(JsonObject event) {
		byte[] jpeg = Base64.getDecoder().decode(event.get("data").getAsString());
		latestFrame.set(jpeg);
		JsonObject ack = new JsonObject();
		ack.addProperty("sessionId", event.get("sessionId").getAsInt());
		cdp.send("Page.screencastFrameAck", ack);
		for (Consumer<byte[]> listener : frameListeners) {
			try {
				listener.accept(jpeg);
			}
			catch (RuntimeException ex) {
				log.debug("Ouvinte de quadros falhou ({})", ex.getClass().getSimpleName());
			}
		}
	}

	private void startScreencast() {
		if (screencasting) {
			return;
		}
		JsonObject options = new JsonObject();
		options.addProperty("format", "jpeg");
		options.addProperty("quality", 80);
		options.addProperty("maxWidth", properties.viewportWidth());
		options.addProperty("maxHeight", properties.viewportHeight());
		cdp.send("Page.startScreencast", options);
		screencasting = true;
	}

	private void stopScreencast() {
		if (screencasting) {
			screencasting = false;
			try {
				cdp.send("Page.stopScreencast");
			}
			catch (RuntimeException ex) {
				log.debug("Screencast não parou ({})", ex.getClass().getSimpleName());
			}
		}
	}

	private void apply(InputEvent event) {
		long timeout = properties.pageLoadTimeout().toMillis();
		switch (event) {
			case InputEvent.Click click -> page.mouse()
				.click(clamp(click.x(), properties.viewportWidth()), clamp(click.y(), properties.viewportHeight()));
			case InputEvent.Scroll scroll -> page.mouse().wheel(scroll.deltaX(), scroll.deltaY());
			case InputEvent.Text text -> page.keyboard()
				.insertText(text.text().length() > MAX_TEXT ? text.text().substring(0, MAX_TEXT) : text.text());
			case InputEvent.Key key -> {
				if (KEYS.contains(key.key())) {
					page.keyboard().press(key.key());
				}
			}
			case InputEvent.Navigate navigate -> page.navigate(navigate.url(),
					new Page.NavigateOptions().setTimeout(timeout).setWaitUntil(WaitUntilState.COMMIT));
			case InputEvent.Back back -> page
				.goBack(new Page.GoBackOptions().setTimeout(timeout).setWaitUntil(WaitUntilState.COMMIT));
		}
	}

	private void followPopup(Page popup) {
		String target = popup.url();
		popup.close();
		if (target != null && target.matches("https?://\\S+")) {
			apply(new InputEvent.Navigate(target));
		}
	}

	/** O navegador caiu ou a página travou: a gravação para e avisa quem espera as partes. */
	private void fail(Exception error) {
		if (broken != null || !running) {
			return;
		}
		broken = error;
		running = false;
		PartRecorder current = recorder;
		if (current != null) {
			current.fail(error);
		}
	}

	private <T> T call(Supplier<T> action, Duration timeout) {
		if (!running || broken != null || !owner.isAlive()) {
			throw new CaptureEngineException("O navegador da captura não está aberto", broken);
		}
		Command<T> command = new Command<>(action);
		commands.add(command);
		try {
			return command.result.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new CaptureEngineException("Interrompido esperando o navegador", ex);
		}
		catch (Exception ex) {
			throw new CaptureEngineException("O navegador não respondeu", ex.getCause() != null ? ex.getCause() : ex);
		}
	}

	private void deleteWorkDir() {
		try (Stream<Path> files = Files.walk(workDir)) {
			files.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
		}
		catch (IOException ex) {
			log.debug("Pasta temporária da captura não foi apagada", ex);
		}
	}

	private static int clamp(int value, int max) {
		return Math.max(0, Math.min(value, max - 1));
	}

	/** Comando executado pela thread dona, com o resultado para quem pediu. */
	private static final class Command<T> implements Runnable {

		final Supplier<T> action;
		final CompletableFuture<T> result = new CompletableFuture<>();

		Command(Supplier<T> action) {
			this.action = action;
		}

		@Override
		public void run() {
			try {
				result.complete(action.get());
			}
			catch (RuntimeException ex) {
				result.completeExceptionally(ex);
			}
		}

	}

}
