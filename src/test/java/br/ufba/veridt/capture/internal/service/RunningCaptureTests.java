package br.ufba.veridt.capture.internal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import br.ufba.veridt.capture.internal.domain.CaptureType;
import br.ufba.veridt.capture.internal.engine.EngineSession;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Role;

class RunningCaptureTests {

	private final AtomicReference<Consumer<byte[]>> motor = new AtomicReference<>();

	@Test
	void quemEntraDepoisRecebeOUltimoQuadroMesmoSemAPaginaMudar() {
		RunningCapture captura = new RunningCapture(UUID.randomUUID(), UUID.randomUUID(), "organizacoes/x/",
				new OrganizationContext(UUID.randomUUID(), Role.ADMINISTRADOR), UUID.randomUUID(), CaptureType.VIDEO,
				"t", "https://exemplo.com/", "a@exemplo.com");
		EngineSession sessao = mock(EngineSession.class);
		when(sessao.onFrame(any())).thenAnswer(chamada -> {
			motor.set(chamada.getArgument(0));
			return (AutoCloseable) () -> {
			};
		});
		captura.attachSession(sessao);
		motor.get().accept(new byte[] { 1 });
		motor.get().accept(new byte[] { 2 });

		List<Byte> recebidos = new ArrayList<>();
		captura.watch(new RunningCapture.Viewer() {

			@Override
			public void frame(byte[] jpeg) {
				recebidos.add(jpeg[0]);
			}

			@Override
			public void ended() {
			}

		});
		motor.get().accept(new byte[] { 3 });

		assertThat(recebidos).containsExactly((byte) 2, (byte) 3);
	}

}
