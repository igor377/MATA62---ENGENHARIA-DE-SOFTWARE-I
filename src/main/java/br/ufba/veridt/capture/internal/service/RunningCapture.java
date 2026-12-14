package br.ufba.veridt.capture.internal.service;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import br.ufba.veridt.capture.internal.domain.CaptureType;
import br.ufba.veridt.capture.internal.engine.EngineSession;
import br.ufba.veridt.capture.internal.engine.InputEvent;
import br.ufba.veridt.capture.internal.engine.PartSink;
import br.ufba.veridt.shared.tenancy.OrganizationContext;

/**
 * Uma captura em execução neste processo. O motor e as rotas só colocam eventos na fila; quem grava no banco é sempre a
 * thread da captura, que tem a organização e o contexto da auditoria. O motor espera a resposta de cada evento, então
 * as partes chegam ao banco em ordem e o arquivo temporário só some depois de salvo.
 */
public final class RunningCapture implements PartSink {

	/** O que acontece com a captura, na ordem em que chega. */
	sealed interface Event {
	}

	record BeforePart(int index, CompletableFuture<Boolean> answer) implements Event {
	}

	record PartClosed(int index, Path file, String pageUrl, Instant startedAt, Instant endedAt,
			CompletableFuture<Void> done) implements Event {
	}

	record Failed(Exception error) implements Event {
	}

	record StopRequested() implements Event {
	}

	/** Quem acompanha a captura ao vivo (CAP-07). */
	public interface Viewer {

		void frame(byte[] jpeg);

		/** A captura terminou; nenhum quadro novo virá. */
		void ended();

	}

	private static final long ENGINE_WAIT_SECONDS = 120;

	private final UUID id;
	private final UUID recordId;
	private final String storagePrefix;
	private final OrganizationContext organization;
	private final UUID userId;
	private final CaptureType type;
	private final String title;
	private final String url;
	private final String recipient;
	private final BlockingQueue<Event> events = new LinkedBlockingQueue<>();
	private final List<Viewer> viewers = new CopyOnWriteArrayList<>();
	private volatile EngineSession session;
	private AutoCloseable engineFrames;
	/** Protege o último quadro e a entrega: quem chega não recebe um quadro velho depois de um novo. */
	private final Object frames = new Object();
	private byte[] lastFrame;
	private boolean finished;

	RunningCapture(UUID id, UUID recordId, String storagePrefix, OrganizationContext organization, UUID userId,
			CaptureType type, String title, String url, String recipient) {
		this.id = id;
		this.recordId = recordId;
		this.storagePrefix = storagePrefix;
		this.organization = organization;
		this.userId = userId;
		this.type = type;
		this.title = title;
		this.url = url;
		this.recipient = recipient;
	}

	@Override
	public boolean beforePart(int index) {
		CompletableFuture<Boolean> answer = new CompletableFuture<>();
		events.add(new BeforePart(index, answer));
		return await(answer, false);
	}

	@Override
	public void partClosed(int index, Path file, String pageUrl, Instant startedAt, Instant endedAt) {
		CompletableFuture<Void> done = new CompletableFuture<>();
		events.add(new PartClosed(index, file, pageUrl, startedAt, endedAt, done));
		await(done, null);
	}

	@Override
	public void failed(Exception error) {
		events.add(new Failed(error));
	}

	/** Pedido do usuário para parar a gravação; a thread da captura conclui. */
	public void requestStop() {
		events.add(new StopRequested());
	}

	Event poll(long millis) throws InterruptedException {
		return events.poll(millis, TimeUnit.MILLISECONDS);
	}

	private static <T> T await(CompletableFuture<T> future, T onTimeout) {
		try {
			return future.get(ENGINE_WAIT_SECONDS, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return onTimeout;
		}
		catch (Exception ex) {
			return onTimeout;
		}
	}

	/** Liga a página aberta aos espectadores; nulo no fim da captura, que avisa e solta os espectadores. */
	synchronized void attachSession(EngineSession session) {
		if (engineFrames != null) {
			try {
				engineFrames.close();
			}
			catch (Exception ex) {
				// Só deixa de receber quadros.
			}
			engineFrames = null;
		}
		this.session = session;
		if (session != null) {
			engineFrames = session.onFrame(this::deliver);
		}
		else {
			finished = true;
			viewers.forEach(Viewer::ended);
			viewers.clear();
		}
	}

	private void deliver(byte[] jpeg) {
		synchronized (frames) {
			lastFrame = jpeg;
			viewers.forEach(viewer -> viewer.frame(jpeg));
		}
	}

	/**
	 * Acompanha a captura ao vivo; os quadros começam quando a página abrir. Quem entra depois recebe de imediato o
	 * último: o navegador só gera quadros quando a página muda, e uma página parada ficaria em branco.
	 *
	 * @return chame {@code close()} para parar de acompanhar
	 */
	public synchronized AutoCloseable watch(Viewer viewer) {
		if (finished) {
			viewer.ended();
			return () -> {
			};
		}
		synchronized (frames) {
			viewers.add(viewer);
			if (lastFrame != null) {
				viewer.frame(lastFrame);
			}
		}
		return () -> viewers.remove(viewer);
	}

	/** Repassa uma ação do usuário à página; sem página aberta, é ignorada. */
	public void dispatch(InputEvent event) {
		EngineSession current = session;
		if (current != null) {
			current.dispatch(event);
		}
	}

	public UUID id() {
		return id;
	}

	public UUID recordId() {
		return recordId;
	}

	String storagePrefix() {
		return storagePrefix;
	}

	public OrganizationContext organization() {
		return organization;
	}

	public UUID userId() {
		return userId;
	}

	public CaptureType type() {
		return type;
	}

	String title() {
		return title;
	}

	String url() {
		return url;
	}

	String recipient() {
		return recipient;
	}

	@Override
	public String toString() {
		return "RunningCapture[id=" + id + ", type=" + type + "]";
	}

}
