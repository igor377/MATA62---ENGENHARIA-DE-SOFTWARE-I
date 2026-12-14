package br.ufba.veridt.capture.internal.service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import br.ufba.veridt.capture.internal.config.CaptureProperties;
import br.ufba.veridt.capture.internal.domain.CaptureState;
import br.ufba.veridt.capture.internal.domain.CaptureType;
import br.ufba.veridt.capture.internal.engine.CaptureEngine;
import br.ufba.veridt.capture.internal.engine.EngineSession;
import br.ufba.veridt.capture.internal.security.UrlGuard;
import br.ufba.veridt.capture.internal.service.RunningCapture.BeforePart;
import br.ufba.veridt.capture.internal.service.RunningCapture.Event;
import br.ufba.veridt.capture.internal.service.RunningCapture.Failed;
import br.ufba.veridt.capture.internal.service.RunningCapture.PartClosed;
import br.ufba.veridt.capture.internal.service.RunningCapture.StopRequested;
import br.ufba.veridt.credits.InsufficientCreditsException;
import br.ufba.veridt.records.NewRecordFile;
import br.ufba.veridt.records.RecordFileKind;
import br.ufba.veridt.storage.FileStorage;
import br.ufba.veridt.storage.StoredFile;

/**
 * Executa uma captura na thread do {@code captureExecutor}, que já tem a organização e o contexto da auditoria de
 * quem iniciou (CAP-03, CAP-04). Cada arquivo vai para o storage e é anexado ao registro assim que fecha, então uma
 * queda perde no máximo a parte em andamento (REQ 09, ADR-0002).
 */
@Component
public class CaptureRunner {

	private static final Logger log = LoggerFactory.getLogger(CaptureRunner.class);

	private static final long POLL_MILLIS = 500;

	private final CaptureEngine engine;
	private final UrlGuard urlGuard;
	private final CaptureSteps steps;
	private final FileStorage storage;
	private final CaptureProperties properties;

	public CaptureRunner(CaptureEngine engine, UrlGuard urlGuard, CaptureSteps steps, FileStorage storage,
			CaptureProperties properties) {
		this.engine = engine;
		this.urlGuard = urlGuard;
		this.steps = steps;
		this.storage = storage;
		this.properties = properties;
	}

	/** Roda a captura até o fim; nunca lança: toda falha vira captura interrompida e estorno. */
	public void run(RunningCapture capture) {
		EngineSession session = null;
		Progress progress = new Progress();
		try {
			try {
				session = engine.open(URI.create(capture.url()), urlGuard::isAllowed);
			}
			catch (RuntimeException ex) {
				// A causa só pelo tipo: a mensagem do navegador traz o endereço, que pode carregar token.
				log.warn("Captura {}: a página não abriu ({}, causa {})", capture.id(), ex.getClass().getSimpleName(),
						ex.getCause() == null ? "-" : ex.getCause().getClass().getSimpleName());
				steps.abort(capture.id(), CaptureState.FALHOU, "PAGINA_NAO_ABRIU");
				return;
			}
			capture.attachSession(session);
			steps.markRunning(capture.id());
			if (capture.type() == CaptureType.TELA) {
				screenshot(capture, session, progress);
			}
			else {
				record(capture, session, progress);
			}
		}
		catch (RuntimeException ex) {
			log.warn("Captura {}: falha do motor ({})", capture.id(), ex.getClass().getSimpleName(), ex);
			abort(capture, progress, "FALHA_DO_MOTOR");
		}
		finally {
			capture.attachSession(null);
			if (session != null) {
				session.close();
			}
		}
	}

	private void screenshot(RunningCapture capture, EngineSession session, Progress progress) {
		byte[] png = session.screenshot();
		StoredFile stored = store(capture.storagePrefix() + "imagem-0001.png", () -> new ByteArrayInputStream(png));
		steps.attach(capture.id(), new NewRecordFile(RecordFileKind.IMAGEM, stored, "image/png",
				pageUrl(session.currentUrl(), capture), Instant.now()));
		progress.saved++;
		steps.complete(capture.id(), null, capture.title(), capture.recipient());
	}

	private void record(RunningCapture capture, EngineSession session, Progress progress) {
		long deadline = System.currentTimeMillis() + properties.maxDuration().toMillis();
		session.startRecording(capture);
		while (progress.endReason == null && progress.failure == null) {
			long remaining = deadline - System.currentTimeMillis();
			if (remaining <= 0) {
				progress.endReason = "DURACAO_MAXIMA";
				break;
			}
			handle(capture, next(capture, Math.min(remaining, POLL_MILLIS), progress), progress, false);
		}
		if (progress.failure == null) {
			// Fecha a parte em andamento numa thread à parte: ela chega pela fila, que só esta thread atende.
			CompletableFuture<Void> stopping = CompletableFuture.runAsync(session::stopRecording);
			while (!stopping.isDone() && !Thread.currentThread().isInterrupted()) {
				handle(capture, next(capture, POLL_MILLIS, progress), progress, true);
			}
			Event late;
			while ((late = next(capture, 0, progress)) != null) {
				handle(capture, late, progress, true);
			}
			if (stopping.isCompletedExceptionally() && progress.failure == null) {
				progress.failure = new IllegalStateException("A gravação não fechou a última parte");
			}
		}
		if (progress.failure != null) {
			log.warn("Captura {}: falha durante a gravação ({})", capture.id(),
					progress.failure.getClass().getSimpleName(), progress.failure);
			abort(capture, progress, "FALHA_DO_MOTOR");
			return;
		}
		steps.complete(capture.id(), progress.endReason, capture.title(), capture.recipient());
	}

	private void handle(RunningCapture capture, Event event, Progress progress, boolean stopping) {
		switch (event) {
			case null -> {
			}
			case BeforePart before -> {
				boolean start = !stopping && startPart(capture, before.index(), progress);
				before.answer().complete(start);
			}
			case PartClosed part -> {
				try {
					savePart(capture, part);
					progress.saved++;
				}
				catch (RuntimeException ex) {
					progress.failure = ex;
				}
				finally {
					part.done().complete(null);
				}
			}
			case Failed failed -> progress.failure = failed.error();
			case StopRequested stop -> {
				if (progress.endReason == null) {
					progress.endReason = "PARADA_PELO_USUARIO";
				}
			}
		}
	}

	/** Cobra o bloco que começa nesta parte (P4); sem saldo, a gravação termina normalmente. */
	private boolean startPart(RunningCapture capture, int index, Progress progress) {
		if (index > 1 && (index - 1) % properties.partsPerBlock() == 0) {
			try {
				steps.debitBlock(capture.id(), properties.blockOfPart(index));
			}
			catch (InsufficientCreditsException ex) {
				progress.endReason = "SALDO_ESGOTADO";
				return false;
			}
		}
		return true;
	}

	private void savePart(RunningCapture capture, PartClosed part) {
		String key = capture.storagePrefix() + "video-%04d.ts".formatted(part.index());
		StoredFile stored = store(key, () -> {
			try {
				return Files.newInputStream(part.file());
			}
			catch (IOException ex) {
				throw new UncheckedIOException(ex);
			}
		});
		steps.attach(capture.id(), new NewRecordFile(RecordFileKind.VIDEO, stored, "video/mp2t",
				pageUrl(part.pageUrl(), capture), part.startedAt()));
	}

	/** Uma nova tentativa: o SeaweedFS recém-reiniciado responde antes de aceitar escrita. */
	private StoredFile store(String key, java.util.function.Supplier<InputStream> content) {
		RuntimeException first;
		try (InputStream in = content.get()) {
			return storage.store(key, in);
		}
		catch (IOException ex) {
			first = new UncheckedIOException(ex);
		}
		catch (RuntimeException ex) {
			first = ex;
		}
		if (first instanceof br.ufba.veridt.storage.FileAlreadyStoredException) {
			throw first;
		}
		try (InputStream in = content.get()) {
			return storage.store(key, in);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private void abort(RunningCapture capture, Progress progress, String reason) {
		try {
			steps.abort(capture.id(), progress.saved > 0 ? CaptureState.INTERROMPIDA : CaptureState.FALHOU, reason);
		}
		catch (RuntimeException ex) {
			// A recuperação da próxima subida (CAP-05) termina o serviço.
			log.error("Captura {}: não foi possível encerrar ({})", capture.id(), ex.getClass().getSimpleName(), ex);
		}
	}

	private static Event next(RunningCapture capture, long millis, Progress progress) {
		try {
			return capture.poll(millis);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			progress.failure = ex;
			return null;
		}
	}

	/** O endereço da página precisa ser http/https para o registro; páginas de erro do navegador usam o pedido. */
	private static String pageUrl(String current, RunningCapture capture) {
		return current != null && current.matches("https?://\\S+") && current.length() <= 2048 ? current
				: capture.url();
	}

	private static final class Progress {

		int saved;
		String endReason;
		Exception failure;

	}

}
