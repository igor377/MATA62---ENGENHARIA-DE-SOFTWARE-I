package br.ufba.veridt.capture.internal.service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.ufba.veridt.capture.internal.audit.CaptureAuditOperation;
import br.ufba.veridt.capture.internal.config.CaptureProperties;
import br.ufba.veridt.capture.internal.domain.CaptureSession;
import br.ufba.veridt.capture.internal.domain.CaptureState;
import br.ufba.veridt.capture.internal.domain.CaptureType;
import br.ufba.veridt.capture.internal.repository.CaptureSessionRepository;
import br.ufba.veridt.credits.CreditLedger;
import br.ufba.veridt.credits.CreditOrigin;
import br.ufba.veridt.notification.EmailRequested;
import br.ufba.veridt.notification.EmailType;
import br.ufba.veridt.records.NewRecord;
import br.ufba.veridt.records.NewRecordFile;
import br.ufba.veridt.records.RecordRef;
import br.ufba.veridt.records.RecordWriter;
import br.ufba.veridt.shared.audit.AuditLog;

/**
 * Cada passo da captura que grava no banco, numa transação curta: o navegador nunca segura uma transação aberta.
 * Débitos e estornos usam chaves por bloco ({@code captura:<sessão>:bloco:N}, {@code estorno:<sessão>:bloco:N}), então
 * repetir um passo não cobra nem devolve duas vezes (P4).
 */
@Service
public class CaptureSteps {

	private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy 'às' HH:mm:ss")
		.withZone(ZoneId.of("America/Sao_Paulo"));

	private final CaptureSessionRepository sessions;
	private final CreditLedger ledger;
	private final RecordWriter records;
	private final AuditLog auditLog;
	private final ApplicationEventPublisher events;
	private final CaptureProperties properties;

	public CaptureSteps(CaptureSessionRepository sessions, CreditLedger ledger, RecordWriter records,
			AuditLog auditLog, ApplicationEventPublisher events, CaptureProperties properties) {
		this.sessions = sessions;
		this.ledger = ledger;
		this.records = records;
		this.auditLog = auditLog;
		this.events = events;
		this.properties = properties;
	}

	/** Dados de uma captura que começa. */
	public record StartCommand(UUID organizationId, UUID userId, String idempotencyKey, CaptureType type,
			String title, String url, String responsibleName, String responsibleCpf) {

		@Override
		public String toString() {
			return "StartCommand[type=" + type + "]";
		}

	}

	/** Captura criada: a sessão e onde gravar os arquivos. */
	public record Started(CaptureSession session, RecordRef record) {
	}

	@Transactional(readOnly = true)
	public Optional<CaptureSession> findByKey(UUID organizationId, UUID userId, String idempotencyKey) {
		return sessions.findByOrganizationIdAndUserIdAndIdempotencyKey(organizationId, userId, idempotencyKey);
	}

	@Transactional(readOnly = true)
	public Optional<CaptureSession> find(UUID organizationId, UUID id) {
		return sessions.findByIdAndOrganizationId(id, organizationId);
	}

	/**
	 * Debita o primeiro bloco, cria o registro e a sessão (CAP-02). Sem saldo, nada é criado.
	 *
	 * @throws br.ufba.veridt.credits.InsufficientCreditsException sem saldo
	 */
	@Transactional
	public Started start(StartCommand command) {
		UUID id = UUID.randomUUID();
		int credits = command.type() == CaptureType.TELA ? properties.screenshotCredits()
				: properties.videoBlockCredits();
		ledger.debit(command.organizationId(), command.userId(), credits, CreditOrigin.CAPTURA, id, debitKey(id, 1));
		RecordRef record = records.start(command.organizationId(), command.userId(),
				new NewRecord(command.title(), command.url(), command.responsibleName(), command.responsibleCpf()));
		CaptureSession session = sessions.saveAndFlush(new CaptureSession(id, command.organizationId(),
				command.userId(), record.id(), command.idempotencyKey(), command.type(), command.url(), credits,
				Instant.now()));
		auditLog.recordSuccess(CaptureAuditOperation.CAPTURA_INICIADA, command.userId(), id);
		return new Started(session, record);
	}

	@Transactional
	public void markRunning(UUID id) {
		CaptureSession session = lock(id);
		if (session.getState() == CaptureState.INICIANDO) {
			session.moveTo(CaptureState.EM_ANDAMENTO, null, Instant.now());
		}
	}

	/**
	 * Debita o bloco do vídeo que começa (CAP-04). Numa transação própria: sem saldo, a exceção desfaz só este passo e
	 * a gravação conclui com o que já tem.
	 *
	 * @throws br.ufba.veridt.credits.InsufficientCreditsException sem saldo para o bloco
	 */
	@Transactional
	public void debitBlock(UUID id, int block) {
		CaptureSession session = lock(id);
		if (block <= session.getBlocksDebited()) {
			return;
		}
		int credits = properties.videoBlockCredits();
		ledger.debit(session.getOrganizationId(), session.getUserId(), credits, CreditOrigin.CAPTURA, id,
				debitKey(id, block));
		session.blockDebited(credits, Instant.now());
	}

	/** Anexa ao registro um arquivo já gravado no storage e conta a parte. */
	@Transactional
	public void attach(UUID id, NewRecordFile file) {
		CaptureSession session = lock(id);
		records.attach(session.getRecordId(), file);
		session.partSaved(Instant.now());
	}

	/**
	 * Conclui a captura e o registro e pede o e-mail de conclusão (REQ 10, REQ 11b). Repetir não tem efeito.
	 *
	 * @param recipient e-mail do responsável, da cópia da sessão; nulo não envia
	 */
	@Transactional
	public void complete(UUID id, String reason, String title, String recipient) {
		CaptureSession session = lock(id);
		if (session.getState().isFinal()) {
			return;
		}
		Instant now = Instant.now();
		records.complete(session.getRecordId());
		session.moveTo(CaptureState.CONCLUIDA, reason, now);
		auditLog.recordSuccess(CaptureAuditOperation.CAPTURA_CONCLUIDA, session.getUserId(), id);
		if (recipient != null) {
			EmailType type = session.getType() == CaptureType.TELA ? EmailType.CAPTURA_CONCLUIDA
					: EmailType.GRAVACAO_CONCLUIDA;
			events.publishEvent(new EmailRequested(recipient, type, Map.of("titulo", title, "url", session.getUrl(),
					"registroId", session.getRecordId().toString(), "concluidoEm", DATE_TIME.format(now))));
		}
	}

	/**
	 * Encerra a captura por falha (CAP-03, CAP-05): interrompe o registro com o que já foi anexado e estorna só o
	 * último bloco cobrado (P4). Repetir não tem efeito.
	 *
	 * @param state {@code INTERROMPIDA} (havia algo gravado) ou {@code FALHOU}
	 */
	@Transactional
	public void abort(UUID id, CaptureState state, String reason) {
		abort(lock(id), state, reason);
	}

	/** Recuperação na subida (CAP-05): nenhuma captura sobrevive ao processo que a executava. */
	@Transactional
	public int recoverOrganization(UUID organizationId) {
		List<CaptureSession> active = sessions.findByOrganizationIdAndStateIn(organizationId,
				List.of(CaptureState.INICIANDO, CaptureState.EM_ANDAMENTO));
		for (CaptureSession session : active) {
			abort(lock(session.getId()), CaptureState.INTERROMPIDA, "REINICIO_DO_SISTEMA");
		}
		return active.size();
	}

	private void abort(CaptureSession session, CaptureState state, String reason) {
		if (session.getState().isFinal()) {
			return;
		}
		records.interrupt(session.getRecordId());
		int block = session.getBlocksDebited();
		int credits = session.getType() == CaptureType.TELA ? properties.screenshotCredits()
				: properties.videoBlockCredits();
		ledger.credit(session.getOrganizationId(), session.getUserId(), credits, CreditOrigin.CAPTURA,
				session.getId(), "estorno:" + session.getId() + ":bloco:" + block);
		session.refunded(credits);
		session.moveTo(state, reason, Instant.now());
		auditLog.recordFailure(CaptureAuditOperation.CAPTURA_INTERROMPIDA, session.getUserId(), session.getId(),
				reason);
		auditLog.recordSuccess(CaptureAuditOperation.CREDITO_ESTORNADO, session.getUserId(), session.getId());
	}

	private CaptureSession lock(UUID id) {
		return sessions.findForUpdate(id).orElseThrow(() -> new IllegalStateException("Sessão de captura ausente"));
	}

	private static String debitKey(UUID id, int block) {
		return "captura:" + id + ":bloco:" + block;
	}

}
