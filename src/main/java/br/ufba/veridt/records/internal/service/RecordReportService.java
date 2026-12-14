package br.ufba.veridt.records.internal.service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import br.ufba.veridt.anchoring.AnchorProof;
import br.ufba.veridt.anchoring.AnchorSubject;
import br.ufba.veridt.anchoring.EvidenceAnchoring;
import br.ufba.veridt.records.RecordFileKind;
import br.ufba.veridt.records.RecordNotFoundException;
import br.ufba.veridt.records.internal.audit.RecordsAuditOperation;
import br.ufba.veridt.records.internal.domain.ContentRecord;
import br.ufba.veridt.records.internal.domain.ContentRecordFile;
import br.ufba.veridt.records.internal.exception.IntegrityViolationException;
import br.ufba.veridt.records.internal.exception.ReportPendingException;
import br.ufba.veridt.records.internal.report.ReportData;
import br.ufba.veridt.records.internal.report.ReportPdfWriter;
import br.ufba.veridt.records.internal.repository.ContentRecordFileRepository;
import br.ufba.veridt.records.internal.repository.ContentRecordRepository;
import br.ufba.veridt.records.internal.repository.RecordReportRepository;
import br.ufba.veridt.records.internal.repository.RecordReportRepository.StoredReport;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.storage.FileAlreadyStoredException;
import br.ufba.veridt.storage.FileStorage;
import br.ufba.veridt.storage.StorageKeys;
import br.ufba.veridt.storage.StoredFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Relatório do registro (REC-04, REC-08). Gerado uma vez, depois que o registro é ancorado, e guardado no
 * armazenamento com SHA-256 e ID próprio; quem pede de novo recebe o mesmo arquivo, conferido antes de sair.
 */
@Service
public class RecordReportService {

	static final String FILE_NAME = "relatorio.pdf";

	private static final Logger log = LoggerFactory.getLogger(RecordReportService.class);

	private final ContentRecordRepository records;
	private final ContentRecordFileRepository files;
	private final RecordReportRepository reports;
	private final RecordIntegrityVerifier verifier;
	private final EvidenceAnchoring anchoring;
	private final ReportPdfWriter pdf;
	private final FileStorage storage;
	private final AuditLog auditLog;
	private final JsonMapper json;
	private final TransactionTemplate transaction;

	public RecordReportService(ContentRecordRepository records, ContentRecordFileRepository files,
			RecordReportRepository reports, RecordIntegrityVerifier verifier, EvidenceAnchoring anchoring,
			ReportPdfWriter pdf, FileStorage storage, AuditLog auditLog, JsonMapper json,
			PlatformTransactionManager transactionManager) {
		this.records = records;
		this.files = files;
		this.reports = reports;
		this.verifier = verifier;
		this.anchoring = anchoring;
		this.pdf = pdf;
		this.storage = storage;
		this.auditLog = auditLog;
		this.json = json;
		this.transaction = new TransactionTemplate(transactionManager);
	}

	/**
	 * Gera e guarda o relatório de um registro ancorado; nada faz se ele já existe. Precisa da organização do registro
	 * no contexto.
	 *
	 * @return o relatório, ou vazio se o registro não está ancorado ou não passou na verificação de integridade
	 */
	public Optional<StoredReport> generate(UUID organizationId, UUID recordId) {
		Optional<StoredReport> existing = transaction.execute(status -> reports.findByRecord(recordId));
		if (existing.isPresent()) {
			return existing;
		}
		Source source = transaction.execute(status -> load(organizationId, recordId));
		Optional<AnchorProof> proof = anchoring.find(AnchorSubject.record(recordId)).filter(AnchorProof::anchored);
		if (proof.isEmpty()) {
			return Optional.empty();
		}
		Optional<RecordIntegrityVerifier.Issue> issue = verifier.verify(source.files());
		if (issue.isPresent()) {
			log.error("Registro {} não passou na verificação de integridade; relatório não gerado", recordId);
			auditLog.recordFailure(RecordsAuditOperation.VERIFICACAO_INTEGRIDADE, null, recordId,
					issue.get().detail());
			return Optional.empty();
		}
		UUID reportId = UUID.randomUUID();
		byte[] bytes = pdf.write(data(reportId, source, proof.get()));
		String key = StorageKeys.organizationPrefix(organizationId) + "registros/" + recordId + "/" + FILE_NAME;
		StoredFile stored = store(key, bytes);
		StoredReport report = new StoredReport(reportId, recordId, stored.key(), stored.sha256(), stored.size(),
				Instant.now().truncatedTo(ChronoUnit.MICROS));
		return transaction.execute(status -> {
			if (reports.insertIfAbsent(report, organizationId)) {
				auditLog.recordSuccess(RecordsAuditOperation.RELATORIO_GERADO, null, recordId);
			}
			return reports.findByRecord(recordId);
		});
	}

	/**
	 * REC-08: envia o PDF guardado, depois de conferir o SHA-256. Registro de outra organização é "não encontrado";
	 * registro ainda não ancorado é 409 {@code RELATORIO_PENDENTE}.
	 */
	public void download(UUID organizationId, UUID userId, String id, ExportTarget target) throws IOException {
		UUID recordId = RecordIds.parse(id);
		Source source = transaction.execute(status -> load(organizationId, recordId));
		StoredReport report = transaction.execute(status -> reports.findByRecord(recordId))
			.or(() -> generate(organizationId, recordId))
			.orElseThrow(ReportPendingException::new);
		byte[] bytes;
		try (InputStream input = storage.open(report.storageKey())) {
			bytes = input.readAllBytes();
		}
		MessageDigest digest = Sha256.newDigest();
		digest.update(bytes);
		if (!Sha256.hex(digest).equals(report.sha256())) {
			auditLog.recordFailure(RecordsAuditOperation.VERIFICACAO_INTEGRIDADE, userId, recordId, "RELATORIO_DIVERGENTE");
			throw new IntegrityViolationException();
		}
		try (OutputStream output = target.open("relatorio-registro-%06d.pdf".formatted(source.record().getNumber()))) {
			output.write(bytes);
		}
		auditLog.recordSuccess(RecordsAuditOperation.EXPORTACAO_RELATORIO, userId, recordId);
	}

	/**
	 * Bytes do relatório, para o ZIP; gera agora se o registro já foi ancorado e a geração após a ancoragem ainda não
	 * terminou. Vazio se o registro não está ancorado.
	 */
	public Optional<byte[]> storedBytes(UUID organizationId, UUID recordId) throws IOException {
		Optional<StoredReport> report = transaction.execute(status -> reports.findByRecord(recordId))
			.or(() -> generate(organizationId, recordId));
		if (report.isEmpty()) {
			return Optional.empty();
		}
		try (InputStream input = storage.open(report.get().storageKey())) {
			return Optional.of(input.readAllBytes());
		}
	}

	private Source load(UUID organizationId, UUID recordId) {
		ContentRecord record = records.findByIdAndOrganizationId(recordId, organizationId)
			.orElseThrow(RecordNotFoundException::new);
		return new Source(record, files.findByRecordIdOrderByPositionAsc(recordId));
	}

	/** Uma tentativa anterior pode ter gravado o arquivo e caído antes da linha: reaproveita o que está guardado. */
	private StoredFile store(String key, byte[] bytes) {
		try {
			return storage.store(key, new ByteArrayInputStream(bytes));
		}
		catch (FileAlreadyStoredException ex) {
			return storage.find(key).orElseThrow(() -> ex);
		}
	}

	private ReportData data(UUID reportId, Source source, AnchorProof proof) {
		ContentRecord record = source.record();
		List<ReportData.File> reportFiles = source.files()
			.stream()
			.map(file -> new ReportData.File(file.getPosition(), file.getName(), file.getKind().name(),
					file.getSizeBytes(), file.getSha256(), file.getPageUrl(), file.getCapturedAt()))
			.toList();
		int images = (int) source.files().stream().filter(file -> file.getKind() == RecordFileKind.IMAGEM).count();
		JsonNode manifest = json.readTree(proof.manifest());
		return new ReportData(reportId, record.getId(), record.getNumber(), record.getTitle(), record.getUrl(),
				record.getStatus().name(), record.getResponsibleName(), record.getResponsibleCpf(),
				record.getStartedAt(), record.getFinishedAt(), images, source.files().size() - images, reportFiles,
				proof.sha256(), proof.timestampedAt(), proof.timestampAuthority(), proof.anchoredAt(),
				manifest.path("instalacao").asString(), manifest.path("versaoSoftware").asString());
	}

	private record Source(ContentRecord record, List<ContentRecordFile> files) {
	}

}
