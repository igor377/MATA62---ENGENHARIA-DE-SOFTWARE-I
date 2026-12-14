package br.ufba.veridt.capture.internal.service;

import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import br.ufba.veridt.capture.internal.domain.CaptureSession;
import br.ufba.veridt.capture.internal.domain.CaptureState;
import br.ufba.veridt.capture.internal.domain.CaptureType;
import br.ufba.veridt.capture.internal.exception.CaptureCapacityException;
import br.ufba.veridt.capture.internal.exception.CaptureNotFoundException;
import br.ufba.veridt.capture.internal.security.UrlGuard;
import br.ufba.veridt.capture.internal.service.CaptureSteps.StartCommand;
import br.ufba.veridt.capture.internal.service.CaptureSteps.Started;
import br.ufba.veridt.shared.session.ResponsiblePerson;
import br.ufba.veridt.shared.tenancy.OrganizationContext;

/**
 * Entrada das rotas de captura (CAP-02, CAP-07). Só quem iniciou controla a captura; de outro membro ou de outra
 * organização, a captura não existe (404).
 */
@Service
public class CaptureService {

	/** Captura devolvida à rota e se ela acabou de ser criada (201/202) ou já existia pela mesma chave (200). */
	public record Outcome(CaptureSession session, boolean created) {
	}

	private final CaptureSteps steps;
	private final CaptureRunner runner;
	private final CaptureRegistry registry;
	private final UrlGuard urlGuard;
	private final TaskExecutor executor;

	public CaptureService(CaptureSteps steps, CaptureRunner runner, CaptureRegistry registry, UrlGuard urlGuard,
			@Qualifier("captureExecutor") TaskExecutor executor) {
		this.steps = steps;
		this.runner = runner;
		this.registry = registry;
		this.urlGuard = urlGuard;
		this.executor = executor;
	}

	/**
	 * Inicia a captura: confere a URL, reserva a vaga, debita, cria o registro e dispara a execução. Repetir a mesma
	 * chave devolve a mesma captura, sem nova cobrança.
	 */
	public Outcome start(OrganizationContext organization, UUID userId, ResponsiblePerson responsible, CaptureType type,
			String title, String url, String idempotencyKey) {
		UUID organizationId = organization.organizationId();
		var existing = steps.findByKey(organizationId, userId, idempotencyKey);
		if (existing.isPresent()) {
			return new Outcome(existing.get(), false);
		}
		String checkedUrl = urlGuard.check(url).toString();
		if (!registry.tryReserveSlot()) {
			throw new CaptureCapacityException();
		}
		Started started;
		try {
			started = steps.start(new StartCommand(organizationId, userId, idempotencyKey, type, title.strip(),
					checkedUrl, responsible.name(), responsible.cpf()));
		}
		catch (DataIntegrityViolationException ex) {
			registry.releaseSlot();
			// Duas requisições com a mesma chave ao mesmo tempo: a outra criou.
			return steps.findByKey(organizationId, userId, idempotencyKey)
				.map(session -> new Outcome(session, false))
				.orElseThrow(() -> ex);
		}
		catch (RuntimeException ex) {
			registry.releaseSlot();
			throw ex;
		}
		RunningCapture capture = new RunningCapture(started.session().getId(), started.record().id(),
				started.record().storagePrefix(), organization, userId, type, title.strip(), checkedUrl,
				responsible.email());
		registry.add(capture);
		try {
			executor.execute(() -> {
				try {
					runner.run(capture);
				}
				finally {
					registry.remove(capture.id());
					registry.releaseSlot();
				}
			});
		}
		catch (RejectedExecutionException ex) {
			registry.remove(capture.id());
			registry.releaseSlot();
			steps.abort(capture.id(), CaptureState.FALHOU, "SEM_CAPACIDADE");
			throw new CaptureCapacityException();
		}
		return new Outcome(started.session(), true);
	}

	public CaptureSession get(OrganizationContext organization, UUID userId, UUID id) {
		return steps.find(organization.organizationId(), id)
			.filter(session -> session.getUserId().equals(userId))
			.orElseThrow(CaptureNotFoundException::new);
	}

	/**
	 * Pede o fim da gravação (CAP-04). A thread da captura fecha a última parte e conclui; a resposta traz o estado do
	 * momento do pedido. Parar uma captura já encerrada não tem efeito.
	 */
	public CaptureSession stop(OrganizationContext organization, UUID userId, UUID id) {
		CaptureSession session = get(organization, userId, id);
		registry.find(id).ifPresent(RunningCapture::requestStop);
		return session;
	}

	/** A captura em execução, se for do membro e da organização (captura ao vivo, CAP-07). */
	public RunningCapture running(UUID organizationId, UUID userId, UUID id) {
		return registry.find(id)
			.filter(capture -> capture.organization().organizationId().equals(organizationId)
					&& capture.userId().equals(userId))
			.orElseThrow(CaptureNotFoundException::new);
	}

}
