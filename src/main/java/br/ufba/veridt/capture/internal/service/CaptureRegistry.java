package br.ufba.veridt.capture.internal.service;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

import org.springframework.stereotype.Component;

import br.ufba.veridt.capture.internal.config.CaptureProperties;

/**
 * Capturas em execução neste processo e as vagas simultâneas ({@code veridt.capture.max-concurrent}, CAP-06). A vaga é
 * reservada antes do débito: sem vaga, nada é cobrado.
 */
@Component
public class CaptureRegistry {

	private final Map<UUID, RunningCapture> running = new ConcurrentHashMap<>();
	private final Semaphore slots;

	public CaptureRegistry(CaptureProperties properties) {
		this.slots = new Semaphore(properties.maxConcurrent());
	}

	boolean tryReserveSlot() {
		return slots.tryAcquire();
	}

	void releaseSlot() {
		slots.release();
	}

	void add(RunningCapture capture) {
		running.put(capture.id(), capture);
	}

	void remove(UUID id) {
		running.remove(id);
	}

	public Optional<RunningCapture> find(UUID id) {
		return Optional.ofNullable(running.get(id));
	}

}
