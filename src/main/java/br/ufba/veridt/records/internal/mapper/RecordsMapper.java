package br.ufba.veridt.records.internal.mapper;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;

import br.ufba.veridt.anchoring.AnchorProof;
import br.ufba.veridt.records.RecordFileKind;
import br.ufba.veridt.records.internal.domain.ContentRecord;
import br.ufba.veridt.records.internal.domain.ContentRecordFile;
import br.ufba.veridt.records.internal.dto.ExportManifest;
import br.ufba.veridt.records.internal.dto.RecordDetailsResponse;
import br.ufba.veridt.records.internal.dto.RecordFileResponse;
import br.ufba.veridt.records.internal.dto.RecordPageResponse;
import br.ufba.veridt.records.internal.dto.RecordSummaryResponse;

@Component
public class RecordsMapper {

	public RecordSummaryResponse toSummary(ContentRecord record) {
		return new RecordSummaryResponse(record.getId(), record.getNumber(), record.getTitle(), record.getUrl(),
				record.getStatus(), record.getStartedAt(), record.getFinishedAt());
	}

	public RecordPageResponse toPage(Page<ContentRecord> page) {
		return new RecordPageResponse(page.getContent().stream().map(this::toSummary).toList(), page.getNumber(),
				page.getSize(), page.getTotalElements(), page.getTotalPages());
	}

	public RecordDetailsResponse toDetails(ContentRecord record, List<ContentRecordFile> files,
			Optional<AnchorProof> anchoring) {
		List<RecordFileKind> dataTypes = files.stream().map(ContentRecordFile::getKind).distinct().sorted().toList();
		int images = (int) files.stream().filter(file -> file.getKind() == RecordFileKind.IMAGEM).count();
		return new RecordDetailsResponse(record.getId(), record.getNumber(), record.getTitle(), record.getUrl(),
				record.getStatus(), record.getStartedAt(), record.getFinishedAt(), record.getResponsibleName(),
				dataTypes, images, files.size() - images, files.stream().map(this::toFile).toList(),
				anchoring.map(proof -> proof.state().name()).orElse(null),
				anchoring.map(AnchorProof::anchoredAt).orElse(null));
	}

	public ExportManifest toManifest(ContentRecord record, List<ContentRecordFile> files) {
		return new ExportManifest(record.getNumber(), record.getId(), record.getTitle(), record.getUrl(),
				record.getStatus(), record.getStartedAt(), record.getFinishedAt(),
				files.stream()
					.map(file -> new ExportManifest.File(file.getPosition(), file.getName(), file.getKind(),
							file.getSizeBytes(), file.getSha256(), file.getPageUrl(), file.getCapturedAt()))
					.toList());
	}

	private RecordFileResponse toFile(ContentRecordFile file) {
		return new RecordFileResponse(file.getPosition(), file.getName(), file.getKind(), file.getSizeBytes(),
				file.getSha256(), file.getPageUrl(), file.getCapturedAt());
	}

}
