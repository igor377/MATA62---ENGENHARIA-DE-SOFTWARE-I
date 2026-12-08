package br.ufba.veridt.identity.internal.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Contador de tentativas em janela deslizante, na memória: a instalação roda numa única instância, e reiniciá-la zera
 * os contadores. As chaves levam e-mail ou IP, então nunca vão para log nem para o banco.
 */
@Component
public class AttemptLimiter {

	/** Nada é contado por mais tempo que isto. */
	private static final Duration LONGEST_WINDOW = Duration.ofHours(24);

	/**
	 * @param allowed a tentativa pode seguir e foi contada
	 * @param firstRejection primeira recusa desde que a chave encheu, para auditar uma vez só
	 * @param retryAfter quanto esperar quando recusada
	 */
	public record Decision(boolean allowed, boolean firstRejection, Duration retryAfter) {
	}

	private static final class Window {

		private final Deque<Instant> attempts = new ArrayDeque<>();
		private boolean rejected;

	}

	private final Map<String, Window> windows = new ConcurrentHashMap<>();
	private final Clock clock;

	@Autowired
	public AttemptLimiter() {
		this(Clock.systemUTC());
	}

	AttemptLimiter(Clock clock) {
		this.clock = clock;
	}

	/** Conta a tentativa se ainda couber; a conferência e a contagem são atômicas por chave. */
	public Decision acquire(String key, int max, Duration length) {
		Instant now = clock.instant();
		Decision[] decision = new Decision[1];
		windows.compute(key, (ignored, current) -> {
			Window window = current != null ? current : new Window();
			drop(window, now.minus(length));
			if (window.attempts.size() < max) {
				window.attempts.addLast(now);
				window.rejected = false;
				decision[0] = new Decision(true, false, Duration.ZERO);
			}
			else {
				Duration wait = Duration.between(now, window.attempts.getFirst().plus(length));
				decision[0] = new Decision(false, !window.rejected, wait);
				window.rejected = true;
			}
			return window;
		});
		return decision[0];
	}

	/** Desfaz a última contagem: a tentativa não era uma falha. */
	public void release(String key) {
		windows.computeIfPresent(key, (ignored, window) -> {
			window.attempts.pollLast();
			return window.attempts.isEmpty() ? null : window;
		});
	}

	public void reset(String key) {
		windows.remove(key);
	}

	public void clear() {
		windows.clear();
	}

	@Scheduled(fixedDelayString = "PT10M")
	void purge() {
		Instant limit = clock.instant().minus(LONGEST_WINDOW);
		windows.keySet().forEach(key -> windows.computeIfPresent(key, (ignored, window) -> {
			drop(window, limit);
			return window.attempts.isEmpty() ? null : window;
		}));
	}

	private static void drop(Window window, Instant limit) {
		while (!window.attempts.isEmpty() && !window.attempts.getFirst().isAfter(limit)) {
			window.attempts.removeFirst();
		}
	}

}
