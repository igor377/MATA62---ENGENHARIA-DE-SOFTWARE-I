package br.ufba.veridt.capture.internal.engine;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Motor falso (CAP-01): não abre navegador. A imagem e as partes têm conteúdo determinístico, e as partes só fecham
 * quando o teste pede ({@link FakeSession#closePart()}), para os testes controlarem blocos e saldo sem esperar o
 * relógio. Recusado no modo dedicado: não há evidência falsa em instalação de cliente.
 */
public class FakeCaptureEngine implements CaptureEngine {

	/** Assinatura de um arquivo PNG, para o conteúdo parecer uma imagem. */
	private static final byte[] PNG_SIGNATURE = { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n' };

	private final List<FakeSession> sessions = new CopyOnWriteArrayList<>();
	private volatile boolean failOnOpen;

	@Override
	public EngineSession open(URI url, Predicate<String> allowRequest) {
		if (failOnOpen) {
			throw new CaptureEngineException("Falha simulada ao abrir a página");
		}
		FakeSession session = new FakeSession(url.toString());
		sessions.add(session);
		return session;
	}

	/** A próxima abertura de página falha. */
	public void failOnOpen(boolean fail) {
		this.failOnOpen = fail;
	}

	/** A última sessão aberta. */
	public FakeSession lastSession() {
		if (sessions.isEmpty()) {
			throw new IllegalStateException("Nenhuma sessão aberta");
		}
		return sessions.getLast();
	}

	public List<FakeSession> sessions() {
		return List.copyOf(sessions);
	}

	public void reset() {
		sessions.clear();
		failOnOpen = false;
	}

	/** Página aberta pelo motor falso. */
	public static final class FakeSession implements EngineSession {

		private final List<InputEvent> received = new CopyOnWriteArrayList<>();
		private final List<Consumer<byte[]>> frameListeners = new CopyOnWriteArrayList<>();
		private volatile String currentUrl;
		private volatile PartSink sink;
		private volatile int currentPart;
		private volatile Instant partStartedAt;
		private volatile boolean closed;
		private volatile boolean failScreenshot;

		FakeSession(String url) {
			this.currentUrl = url;
		}

		@Override
		public String currentUrl() {
			return currentUrl;
		}

		@Override
		public byte[] screenshot() {
			if (failScreenshot) {
				throw new CaptureEngineException("Falha simulada no screenshot");
			}
			byte[] page = ("tela de " + currentUrl).getBytes(StandardCharsets.UTF_8);
			byte[] png = new byte[PNG_SIGNATURE.length + page.length];
			System.arraycopy(PNG_SIGNATURE, 0, png, 0, PNG_SIGNATURE.length);
			System.arraycopy(page, 0, png, PNG_SIGNATURE.length, page.length);
			return png;
		}

		/** O próximo screenshot falha. */
		public void failScreenshot() {
			this.failScreenshot = true;
		}

		/** Como no motor real, retorna logo: a primeira parte começa em outra thread (quem chama atende o sink). */
		@Override
		public synchronized void startRecording(PartSink sink) {
			this.sink = sink;
			Thread.ofVirtual().name("motor-falso").start(() -> {
				synchronized (this) {
					startNext();
				}
			});
		}

		/** Fecha a parte em andamento e começa a seguinte, como o relógio do motor real faria. */
		public synchronized void closePart() {
			if (sink == null || currentPart == 0) {
				throw new IllegalStateException("Não está gravando");
			}
			deliverCurrent();
			startNext();
		}

		/** Simula a queda do navegador no meio da gravação. */
		public void crash() {
			PartSink current = sink;
			sink = null;
			currentPart = 0;
			if (current != null) {
				current.failed(new CaptureEngineException("Queda simulada do navegador"));
			}
		}

		/** Envia um quadro aos ouvintes da captura ao vivo. */
		public void emitFrame(byte[] jpeg) {
			frameListeners.forEach(listener -> listener.accept(jpeg));
		}

		@Override
		public synchronized void stopRecording() {
			if (sink != null && currentPart > 0) {
				deliverCurrent();
			}
			sink = null;
			currentPart = 0;
		}

		@Override
		public void dispatch(InputEvent event) {
			received.add(event);
			if (event instanceof InputEvent.Navigate navigate) {
				currentUrl = navigate.url();
			}
		}

		public List<InputEvent> received() {
			return new ArrayList<>(received);
		}

		@Override
		public AutoCloseable onFrame(Consumer<byte[]> listener) {
			frameListeners.add(listener);
			return () -> frameListeners.remove(listener);
		}

		@Override
		public void close() {
			closed = true;
			sink = null;
			currentPart = 0;
		}

		public boolean isClosed() {
			return closed;
		}

		public int currentPart() {
			return currentPart;
		}

		private void startNext() {
			int next = currentPart + 1;
			PartSink current = sink;
			if (current == null) {
				return;
			}
			if (current.beforePart(next)) {
				currentPart = next;
				partStartedAt = Instant.now();
			}
			else {
				sink = null;
				currentPart = 0;
			}
		}

		private void deliverCurrent() {
			int index = currentPart;
			try {
				Path file = Files.createTempFile("parte-falsa-", ".ts");
				try {
					Files.writeString(file, "parte " + index + " de " + currentUrl);
					sink.partClosed(index, file, currentUrl, partStartedAt, Instant.now());
				}
				finally {
					Files.deleteIfExists(file);
				}
			}
			catch (IOException ex) {
				throw new UncheckedIOException(ex);
			}
		}

	}

}
