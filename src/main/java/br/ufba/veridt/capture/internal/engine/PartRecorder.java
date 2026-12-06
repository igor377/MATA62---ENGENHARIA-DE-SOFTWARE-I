package br.ufba.veridt.capture.internal.engine;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Grava os quadros da tela em partes MPEG-TS de duração fixa (CAP-04, SPK-01). Um {@code ffmpeg} por parte recebe os
 * JPEG do screencast a uma taxa fixa (o screencast só manda quadro quando a tela muda, então o último se repete). O
 * MPEG-TS não precisa de índice no fim: a parte fechada toca sozinha, e uma queda perde só a parte em andamento.
 * <p>
 * Duas threads: a de escrita (quadros, troca de parte) e a de entrega (o {@link PartSink} pode demorar gravando no
 * storage, e a escrita não pode parar enquanto isso, senão o vídeo perde tempo).
 */
final class PartRecorder {

	private static final Logger log = LoggerFactory.getLogger(PartRecorder.class);

	private static final long FFMPEG_EXIT_SECONDS = 30;

	private final PartSink sink;
	private final Supplier<byte[]> latestFrame;
	private final Supplier<String> pageUrl;
	private final Path workDir;
	private final int frameRate;
	private final Duration partDuration;
	private final ScheduledExecutorService writer;
	private final ExecutorService delivery;
	private final CompletableFuture<Void> finished = new CompletableFuture<>();
	private final AtomicBoolean failed = new AtomicBoolean();
	private volatile boolean stopped;
	private volatile Part current;

	PartRecorder(String name, PartSink sink, Supplier<byte[]> latestFrame, Supplier<String> pageUrl, Path workDir,
			int frameRate, Duration partDuration) {
		this.sink = sink;
		this.latestFrame = latestFrame;
		this.pageUrl = pageUrl;
		this.workDir = workDir;
		this.frameRate = frameRate;
		this.partDuration = partDuration;
		this.writer = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name(name + "-escrita").factory());
		this.delivery = Executors.newSingleThreadExecutor(Thread.ofPlatform().name(name + "-entrega").factory());
	}

	/** Pede a primeira parte e começa a escrever; retorna logo. */
	void start() {
		writer.execute(() -> guarded(() -> {
			if (!sink.beforePart(1)) {
				end();
				return;
			}
			current = Part.start(1, workDir, frameRate, partDuration);
		}));
		long period = 1000L / frameRate;
		writer.scheduleAtFixedRate(() -> guarded(this::tick), period, period, TimeUnit.MILLISECONDS);
	}

	/** Fecha e entrega a parte em andamento e espera a entrega de todas. */
	void stop(Duration timeout) {
		writer.execute(() -> guarded(() -> {
			Part last = current;
			current = null;
			if (last != null) {
				finishAndDeliver(last);
			}
			end();
		}));
		try {
			finished.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new CaptureEngineException("Interrompido ao fechar a gravação", ex);
		}
		catch (Exception ex) {
			throw new CaptureEngineException("A gravação não fechou a última parte", ex);
		}
	}

	/** O navegador caiu: descarta a parte em andamento e avisa o sink uma vez. */
	void fail(Exception error) {
		if (!failed.compareAndSet(false, true)) {
			return;
		}
		stopped = true;
		Part part = current;
		current = null;
		if (part != null) {
			part.discard();
		}
		finished.completeExceptionally(error);
		sink.failed(error);
	}

	/** Para tudo sem entregar nada (fechamento da sessão). */
	void close() {
		stopped = true;
		writer.shutdownNow();
		delivery.shutdownNow();
		Part part = current;
		current = null;
		if (part != null) {
			part.discard();
		}
		finished.completeExceptionally(new CaptureEngineException("Sessão fechada"));
	}

	private void tick() throws IOException {
		Part part = current;
		if (stopped || part == null) {
			return;
		}
		byte[] frame = latestFrame.get();
		if (frame != null) {
			part.write(frame);
		}
		if (!part.expired()) {
			return;
		}
		int next = part.index + 1;
		boolean go = sink.beforePart(next);
		// A próxima parte começa antes de a anterior fechar: o vídeo não fica com buraco entre elas.
		current = go ? Part.start(next, workDir, frameRate, partDuration) : null;
		finishAndDeliver(part);
		if (!go) {
			end();
		}
	}

	private void finishAndDeliver(Part part) throws IOException {
		if (part.frames == 0) {
			byte[] frame = latestFrame.get();
			if (frame == null) {
				part.discard();
				throw new CaptureEngineException("Nenhum quadro da tela chegou na parte " + part.index);
			}
			part.write(frame);
		}
		Instant endedAt = part.finish();
		String url = pageUrl.get();
		delivery.execute(() -> {
			try {
				if (!failed.get()) {
					sink.partClosed(part.index, part.file, url, part.startedAt, endedAt);
				}
			}
			finally {
				deleteQuietly(part.file);
			}
		});
	}

	/** Depois da última entrega, a gravação terminou. */
	private void end() {
		stopped = true;
		delivery.execute(() -> finished.complete(null));
	}

	private void guarded(ThrowingRunnable step) {
		try {
			step.run();
		}
		catch (Exception ex) {
			fail(ex);
		}
	}

	private static void deleteQuietly(Path file) {
		try {
			Files.deleteIfExists(file);
		}
		catch (IOException ex) {
			log.debug("Arquivo temporário da parte não foi apagado", ex);
		}
	}

	@FunctionalInterface
	private interface ThrowingRunnable {

		void run() throws Exception;

	}

	/** Uma parte em gravação: o processo do ffmpeg e o arquivo que ele escreve. */
	private static final class Part {

		final int index;
		final Path file;
		final Instant startedAt;
		final long deadline;
		final Process ffmpeg;
		final OutputStream input;
		int frames;

		private Part(int index, Path file, Process ffmpeg, Duration duration) {
			this.index = index;
			this.file = file;
			this.ffmpeg = ffmpeg;
			this.input = ffmpeg.getOutputStream();
			this.startedAt = Instant.now();
			this.deadline = System.nanoTime() + duration.toNanos();
		}

		static Part start(int index, Path workDir, int frameRate, Duration duration) throws IOException {
			Path file = workDir.resolve("parte-%04d.ts".formatted(index));
			String rate = String.valueOf(frameRate);
			// ultrafast: com veryfast o ffmpeg ficou atrás do tempo real em 4 CPUs (SPK-01) e o atraso só cresce.
			Process ffmpeg = new ProcessBuilder(List.of("ffmpeg", "-hide_banner", "-loglevel", "error", "-f",
					"image2pipe", "-framerate", rate, "-c:v", "mjpeg", "-i", "-", "-vf",
					"scale=trunc(iw/2)*2:trunc(ih/2)*2", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt",
					"yuv420p", "-g", String.valueOf(frameRate * 2), "-f", "mpegts", file.toString()))
				.redirectOutput(ProcessBuilder.Redirect.DISCARD)
				.redirectError(ProcessBuilder.Redirect.DISCARD)
				.start();
			return new Part(index, file, ffmpeg, duration);
		}

		void write(byte[] frame) throws IOException {
			input.write(frame);
			input.flush();
			frames++;
		}

		boolean expired() {
			return System.nanoTime() - deadline >= 0;
		}

		Instant finish() throws IOException {
			input.close();
			try {
				if (!ffmpeg.waitFor(FFMPEG_EXIT_SECONDS, TimeUnit.SECONDS)) {
					ffmpeg.destroyForcibly();
					throw new CaptureEngineException("O ffmpeg não fechou a parte " + index);
				}
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				ffmpeg.destroyForcibly();
				throw new CaptureEngineException("Interrompido ao fechar a parte " + index, ex);
			}
			if (ffmpeg.exitValue() != 0) {
				throw new CaptureEngineException("O ffmpeg terminou com código " + ffmpeg.exitValue());
			}
			return Instant.now();
		}

		void discard() {
			ffmpeg.destroyForcibly();
			deleteQuietly(file);
		}

	}

}
