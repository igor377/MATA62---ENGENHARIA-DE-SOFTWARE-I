package br.ufba.veridt.identity.internal.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class AttemptLimiterTests {

	private static final Duration JANELA = Duration.ofMinutes(15);

	private final Relogio relogio = new Relogio();
	private final AttemptLimiter limitador = new AttemptLimiter(relogio);

	@Test
	void recusaDepoisDoMaximoEDizQuantoEsperar() {
		limitador.acquire("a", 2, JANELA);
		relogio.avancar(Duration.ofMinutes(5));
		limitador.acquire("a", 2, JANELA);

		AttemptLimiter.Decision recusada = limitador.acquire("a", 2, JANELA);

		assertThat(recusada.allowed()).isFalse();
		assertThat(recusada.firstRejection()).isTrue();
		assertThat(recusada.retryAfter()).isEqualTo(Duration.ofMinutes(10));
		assertThat(limitador.acquire("a", 2, JANELA).firstRejection()).isFalse();
		assertThat(limitador.acquire("b", 2, JANELA).allowed()).isTrue();
	}

	@Test
	void janelaDeslizanteLiberaQuandoATentativaMaisAntigaVence() {
		limitador.acquire("a", 1, JANELA);
		relogio.avancar(JANELA);

		assertThat(limitador.acquire("a", 1, JANELA).allowed()).isTrue();
	}

	@Test
	void devolverEZerarLiberamVagas() {
		limitador.acquire("a", 1, JANELA);
		limitador.release("a");
		assertThat(limitador.acquire("a", 1, JANELA).allowed()).isTrue();

		limitador.reset("a");
		assertThat(limitador.acquire("a", 1, JANELA).allowed()).isTrue();
	}

	private static final class Relogio extends Clock {

		private Instant agora = Instant.parse("2026-12-08T12:00:00Z");

		void avancar(Duration quanto) {
			agora = agora.plus(quanto);
		}

		@Override
		public Instant instant() {
			return agora;
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

	}

}
