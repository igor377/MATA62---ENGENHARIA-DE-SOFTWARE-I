package br.ufba.veridt.anchoring.internal.listener;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import br.ufba.veridt.anchoring.internal.service.AnchorProcessor;
import br.ufba.veridt.anchoring.internal.service.AnchoringService.AnchorRequested;

/**
 * Tenta a ancoragem logo depois do commit de quem pediu, em outra thread: quem concluiu o registro não espera os
 * serviços externos. Se falhar, a rodada agendada ({@code AnchoringWorker}) tenta de novo.
 */
@Component
class AnchorRequestedListener {

	private final AnchorProcessor processor;

	AnchorRequestedListener(AnchorProcessor processor) {
		this.processor = processor;
	}

	@Async("applicationTaskExecutor")
	@TransactionalEventListener(fallbackExecution = true)
	void on(AnchorRequested event) {
		processor.process(event.organizationId(), event.anchorId());
	}

}
