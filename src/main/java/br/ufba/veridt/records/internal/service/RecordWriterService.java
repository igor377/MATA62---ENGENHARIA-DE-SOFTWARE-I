package br.ufba.veridt.records.internal.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import br.ufba.veridt.anchoring.AnchorSubject;
import br.ufba.veridt.anchoring.EvidenceAnchoring;
import br.ufba.veridt.records.NewRecord;
import br.ufba.veridt.records.NewRecordFile;
import br.ufba.veridt.records.RecordClosedException;
import br.ufba.veridt.records.RecordFileAlreadyAttachedException;
import br.ufba.veridt.records.RecordFileKind;
import br.ufba.veridt.records.RecordFileMismatchException;
import br.ufba.veridt.records.RecordFileOutsideOrganizationException;
import br.ufba.veridt.records.RecordFileRef;
import br.ufba.veridt.records.RecordNotFoundException;
import br.ufba.veridt.records.RecordRef;
import br.ufba.veridt.records.RecordStatus;
import br.ufba.veridt.records.RecordWriter;
import br.ufba.veridt.records.internal.audit.RecordsAuditOperation;
import br.ufba.veridt.records.internal.mapper.RecordsMapper;
import br.ufba.veridt.records.internal.domain.ContentRecord;
import br.ufba.veridt.records.internal.domain.ContentRecordFile;
import br.ufba.veridt.records.internal.repository.ContentRecordFileRepository;
import br.ufba.veridt.records.internal.repository.ContentRecordRepository;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.storage.FileStorage;
import br.ufba.veridt.storage.StorageKeys;
import jakarta.validation.Valid;

@Service
@Validated
public class RecordWriterService implements RecordWriter {

	private static final Map<String, String> EXTENSIONS = Map.of("image/png", "png", "image/jpeg", "jpg",
			"image/webp", "webp", "video/webm", "webm", "video/mp4", "mp4", "video/mp2t", "ts");

	private final ContentRecordRepository records;
	private final ContentRecordFileRepository files;
	private final FileStorage storage;
	private final AuditLog auditLog;
	private final EvidenceAnchoring anchoring;
	private final RecordsMapper mapper;

	public RecordWriterService(ContentRecordRepository records, ContentRecordFileRepository files,
			FileStorage storage, AuditLog auditLog, EvidenceAnchoring anchoring, RecordsMapper mapper) {
		this.records = records;
		this.files = files;
		this.storage = storage;
		this.auditLog = auditLog;
		this.anchoring = anchoring;
		this.mapper = mapper;
	}

	@Override
	@Transactional
	public RecordRef start(UUID organizationId, UUID userId, @Valid NewRecord request) {
		Objects.requireNonNull(organizationId, "organizationId");
		ContentRecord record = records.saveAndFlush(new ContentRecord(organizationId, userId, request.title(),
				request.url(), request.responsibleName(), request.responsibleCpf(), Instant.now()));
		auditLog.recordSuccess(RecordsAuditOperation.REGISTRO_INICIADO, userId, record.getId());
		return new RecordRef(record.getId(), record.getNumber(),
				StorageKeys.organizationPrefix(organizationId) + "registros/" + record.getId() + "/");
	}

	@Override
	@Transactional
	public RecordFileRef attach(UUID recordId, @Valid NewRecordFile request) {
		ContentRecord record = records.findForUpdate(recordId).orElseThrow(RecordNotFoundException::new);
		if (!record.isInProgress()) {
			auditLog.recordFailure(RecordsAuditOperation.ARQUIVO_ANEXADO, record.getUserId(), record.getId(),
					"REGISTRO_ENCERRADO");
			throw new RecordClosedException();
		}
		// Registros anteriores à V12 sem organização aceitam a chave antiga.
		if (record.getOrganizationId() != null
				&& !request.stored().key().startsWith(StorageKeys.organizationPrefix(record.getOrganizationId()))) {
			auditLog.recordFailure(RecordsAuditOperation.ARQUIVO_ANEXADO, record.getUserId(), record.getId(),
					"ARQUIVO_FORA_DA_ORGANIZACAO");
			throw new RecordFileOutsideOrganizationException();
		}
		boolean matches = storage.find(request.stored().key()).filter(request.stored()::equals).isPresent();
		if (!matches) {
			auditLog.recordFailure(RecordsAuditOperation.ARQUIVO_ANEXADO, record.getUserId(), record.getId(),
					"ARQUIVO_DIVERGENTE");
			throw new RecordFileMismatchException();
		}
		if (files.existsByStorageKey(request.stored().key())) {
			throw new RecordFileAlreadyAttachedException();
		}
		int position = files.maxPosition(recordId) + 1;
		ContentRecordFile file = files.saveAndFlush(new ContentRecordFile(recordId, position, request.kind(),
				name(request.kind(), position, request.contentType()), request.stored().key(), request.contentType(),
				request.stored().size(), request.stored().sha256(), request.pageUrl(), request.capturedAt()));
		auditLog.recordSuccess(RecordsAuditOperation.ARQUIVO_ANEXADO, record.getUserId(), record.getId());
		return new RecordFileRef(file.getId(), position, file.getName());
	}

	@Override
	@Transactional
	public void complete(UUID recordId) {
		finish(recordId, RecordStatus.CONCLUIDO, RecordsAuditOperation.REGISTRO_CONCLUIDO);
	}

	@Override
	@Transactional
	public void interrupt(UUID recordId) {
		finish(recordId, RecordStatus.INTERROMPIDO, RecordsAuditOperation.REGISTRO_INTERROMPIDO);
	}

	private void finish(UUID recordId, RecordStatus target, RecordsAuditOperation operation) {
		ContentRecord record = records.findForUpdate(recordId).orElseThrow(RecordNotFoundException::new);
		try {
			if (record.finish(target, Instant.now())) {
				auditLog.recordSuccess(operation, record.getUserId(), record.getId());
				requestAnchoring(record);
			}
		}
		catch (RecordClosedException ex) {
			auditLog.recordFailure(operation, record.getUserId(), record.getId(), "REGISTRO_ENCERRADO");
			throw ex;
		}
	}

	/**
	 * ANC-03: o manifesto do registro encerrado (o mesmo do ZIP) é ancorado fora da instalação. Só grava o pedido, na
	 * mesma transação; o carimbo e a assinatura vêm depois, e a falta deles nunca impede o registro de encerrar. Um
	 * registro sem arquivos (a captura falhou antes da primeira imagem) e os anteriores à V12, sem organização, não
	 * têm o que ancorar.
	 */
	private void requestAnchoring(ContentRecord record) {
		List<ContentRecordFile> attached = files.findByRecordIdOrderByPositionAsc(record.getId());
		if (record.getOrganizationId() == null || attached.isEmpty()) {
			return;
		}
		anchoring.request(record.getOrganizationId(), AnchorSubject.record(record.getId()),
				mapper.toManifest(record, attached));
	}

	/** Nome gerado pelo sistema, usado no ZIP e no relatório: {@code imagem-0001.png}, {@code video-0002.webm}. */
	static String name(RecordFileKind kind, int position, String contentType) {
		String prefix = kind == RecordFileKind.IMAGEM ? "imagem" : "video";
		return "%s-%04d.%s".formatted(prefix, position, EXTENSIONS.getOrDefault(contentType, "bin"));
	}

}
