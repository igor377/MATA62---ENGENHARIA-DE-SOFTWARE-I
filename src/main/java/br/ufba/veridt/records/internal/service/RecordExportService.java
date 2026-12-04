package br.ufba.veridt.records.internal.service;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import br.ufba.veridt.records.RecordNotFoundException;
import br.ufba.veridt.records.internal.audit.RecordsAuditOperation;
import br.ufba.veridt.records.internal.domain.ContentRecord;
import br.ufba.veridt.records.internal.domain.ContentRecordFile;
import br.ufba.veridt.records.internal.exception.IntegrityViolationException;
import br.ufba.veridt.records.internal.exception.RecordInProgressException;
import br.ufba.veridt.records.internal.mapper.RecordsMapper;
import br.ufba.veridt.records.internal.repository.ContentRecordFileRepository;
import br.ufba.veridt.records.internal.repository.ContentRecordRepository;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.storage.FileStorage;
import tools.jackson.databind.json.JsonMapper;

/**
 * Exportação em ZIP (REQ 15, REC-05). Verifica a integridade de todos os arquivos antes de enviar o primeiro byte e
 * escreve o ZIP por stream, sem carregar arquivo nenhum inteiro na memória e sem segurar conexão com o banco durante o
 * download. O hash é recalculado de novo durante a cópia: se um arquivo mudar entre a verificação e o envio, o ZIP é
 * abandonado sem o diretório central (inválido) e a falha vai para a auditoria.
 */
@Service
public class RecordExportService {

	static final String MANIFEST = "manifesto.json";

	static final String CHECKSUMS = "SHA256SUMS";

	private static final Logger log = LoggerFactory.getLogger(RecordExportService.class);

	private final ContentRecordRepository records;
	private final ContentRecordFileRepository files;
	private final RecordIntegrityVerifier verifier;
	private final FileStorage storage;
	private final RecordsMapper mapper;
	private final JsonMapper json;
	private final AuditLog auditLog;
	private final TransactionTemplate readOnly;

	public RecordExportService(ContentRecordRepository records, ContentRecordFileRepository files,
			RecordIntegrityVerifier verifier, FileStorage storage, RecordsMapper mapper, JsonMapper json,
			AuditLog auditLog, PlatformTransactionManager transactionManager) {
		this.records = records;
		this.files = files;
		this.verifier = verifier;
		this.storage = storage;
		this.mapper = mapper;
		this.json = json;
		this.auditLog = auditLog;
		this.readOnly = new TransactionTemplate(transactionManager);
		this.readOnly.setReadOnly(true);
	}

	/**
	 * @param organizationId organização ativa: registro de outra organização é "não encontrado"
	 * @param userId quem exporta, para a auditoria
	 */
	public void export(UUID organizationId, UUID userId, String id, ExportTarget target) throws IOException {
		Plan plan = readOnly.execute(status -> load(organizationId, RecordIds.parse(id)));
		ContentRecord record = plan.record();
		if (record.isInProgress()) {
			auditLog.recordFailure(RecordsAuditOperation.EXPORTACAO_ZIP, userId, record.getId(),
					"REGISTRO_EM_ANDAMENTO");
			throw new RecordInProgressException();
		}
		verifier.verify(plan.files()).ifPresent(issue -> {
			auditLog.recordFailure(RecordsAuditOperation.VERIFICACAO_INTEGRIDADE, userId, record.getId(),
					issue.detail());
			throw new IntegrityViolationException();
		});
		write(plan, target.open("registro-%06d.zip".formatted(record.getNumber())));
		auditLog.recordSuccess(RecordsAuditOperation.EXPORTACAO_ZIP, userId, record.getId());
	}

	private Plan load(UUID organizationId, UUID id) {
		ContentRecord record = records.findByIdAndOrganizationId(id, organizationId)
			.orElseThrow(RecordNotFoundException::new);
		return new Plan(record, files.findByRecordIdOrderByPositionAsc(record.getId()));
	}

	/** O ZIP só é finalizado (diretório central) se todos os arquivos conferirem durante a cópia. */
	private void write(Plan plan, OutputStream target) throws IOException {
		ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(target, 8192), StandardCharsets.UTF_8);
		StringBuilder checksums = new StringBuilder();
		for (ContentRecordFile file : plan.files()) {
			zip.putNextEntry(new ZipEntry(file.getName()));
			String sha256;
			try (DigestInputStream input = new DigestInputStream(storage.open(file.getStorageKey()),
					Sha256.newDigest())) {
				copy(input, zip);
				sha256 = Sha256.hex(input.getMessageDigest());
			}
			if (!sha256.equals(file.getSha256())) {
				UUID recordId = plan.record().getId();
				log.error("Arquivo do registro {} mudou durante a exportação; ZIP abandonado", recordId);
				auditLog.recordFailure(RecordsAuditOperation.VERIFICACAO_INTEGRIDADE, plan.record().getUserId(),
						recordId, "ARQUIVO_DIVERGENTE:" + file.getPosition());
				throw new IntegrityViolationException();
			}
			zip.closeEntry();
			checksums.append(file.getSha256()).append("  ").append(file.getName()).append('\n');
		}
		zip.putNextEntry(new ZipEntry(MANIFEST));
		zip.write(json.writeValueAsBytes(mapper.toManifest(plan.record(), plan.files())));
		zip.closeEntry();
		zip.putNextEntry(new ZipEntry(CHECKSUMS));
		zip.write(checksums.toString().getBytes(StandardCharsets.UTF_8));
		zip.closeEntry();
		zip.finish();
		zip.flush();
	}

	private static void copy(InputStream input, OutputStream output) throws IOException {
		byte[] buffer = new byte[8192];
		int read;
		while ((read = input.read(buffer)) != -1) {
			output.write(buffer, 0, read);
		}
	}

	private record Plan(ContentRecord record, List<ContentRecordFile> files) {
	}

}
