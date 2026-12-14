package br.ufba.veridt.capture;

import static br.ufba.veridt.capture.internal.domain.CaptureState.CONCLUIDA;
import static br.ufba.veridt.capture.internal.domain.CaptureState.EM_ANDAMENTO;
import static br.ufba.veridt.capture.internal.domain.CaptureState.FALHOU;
import static br.ufba.veridt.capture.internal.domain.CaptureState.INICIANDO;
import static br.ufba.veridt.capture.internal.domain.CaptureState.INTERROMPIDA;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import br.ufba.veridt.capture.internal.config.CaptureProperties;
import br.ufba.veridt.capture.internal.domain.CaptureState;

/** Máquina de estados da captura (CAP-01) e a conta de blocos e partes da P4, sem banco. */
class CaptureStateTests {

	@Test
	void iniciandoPodeComecarOuTerminar() {
		assertThat(INICIANDO.canMoveTo(EM_ANDAMENTO)).isTrue();
		assertThat(INICIANDO.canMoveTo(CONCLUIDA)).isTrue();
		assertThat(INICIANDO.canMoveTo(INTERROMPIDA)).isTrue();
		assertThat(INICIANDO.canMoveTo(FALHOU)).isTrue();
		assertThat(INICIANDO.isFinal()).isFalse();
	}

	@Test
	void emAndamentoSoTermina() {
		assertThat(EM_ANDAMENTO.canMoveTo(CONCLUIDA)).isTrue();
		assertThat(EM_ANDAMENTO.canMoveTo(INTERROMPIDA)).isTrue();
		assertThat(EM_ANDAMENTO.canMoveTo(FALHOU)).isTrue();
		assertThat(EM_ANDAMENTO.canMoveTo(INICIANDO)).isFalse();
		assertThat(EM_ANDAMENTO.canMoveTo(EM_ANDAMENTO)).isFalse();
	}

	@ParameterizedTest
	@EnumSource(names = { "CONCLUIDA", "INTERROMPIDA", "FALHOU" })
	void estadoFinalNaoMuda(CaptureState state) {
		assertThat(state.isFinal()).isTrue();
		for (CaptureState next : CaptureState.values()) {
			assertThat(state.canMoveTo(next)).isFalse();
		}
	}

	@Test
	void blocosContamAsPartes() {
		CaptureProperties properties = properties(Duration.ofMinutes(5), Duration.ofSeconds(30));

		assertThat(properties.partsPerBlock()).isEqualTo(10);
		assertThat(properties.blockOfPart(1)).isEqualTo(1);
		assertThat(properties.blockOfPart(10)).isEqualTo(1);
		assertThat(properties.blockOfPart(11)).isEqualTo(2);
		assertThat(properties.blockOfPart(21)).isEqualTo(3);
	}

	@Test
	void blocoPrecisaSerMultiploDaParte() {
		org.assertj.core.api.Assertions
			.assertThatIllegalArgumentException()
			.isThrownBy(() -> properties(Duration.ofSeconds(50), Duration.ofSeconds(30)));
		org.assertj.core.api.Assertions
			.assertThatIllegalArgumentException()
			.isThrownBy(() -> properties(Duration.ofSeconds(10), Duration.ofSeconds(30)));
	}

	static CaptureProperties properties(Duration block, Duration part) {
		return new CaptureProperties(CaptureProperties.Engine.FAKE, 1, 2, block, part, Duration.ofHours(1),
				Duration.ofSeconds(30), 2, 5, 1280, 720, false, List.of("http://localhost:3000"), false);
	}

}
