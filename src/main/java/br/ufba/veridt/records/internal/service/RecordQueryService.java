package br.ufba.veridt.records.internal.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.ufba.veridt.anchoring.AnchorSubject;
import br.ufba.veridt.anchoring.EvidenceAnchoring;
import br.ufba.veridt.records.RecordNotFoundException;
import br.ufba.veridt.records.RecordStatus;
import br.ufba.veridt.records.internal.domain.ContentRecord;
import br.ufba.veridt.records.internal.dto.RecordDetailsResponse;
import br.ufba.veridt.records.internal.dto.RecordPageResponse;
import br.ufba.veridt.records.internal.mapper.RecordsMapper;
import br.ufba.veridt.records.internal.repository.ContentRecordFileRepository;
import br.ufba.veridt.records.internal.repository.ContentRecordRepository;
import jakarta.persistence.criteria.Predicate;

/**
 * Listagem e detalhes (REQ 12 e 13). Sempre filtrado pela organização ativa (TEN-04): registro de outra organização é
 * "não encontrado".
 */
@Service
public class RecordQueryService {

	private static final char ESCAPE = '\\';

	private final ContentRecordRepository records;
	private final ContentRecordFileRepository files;
	private final RecordsMapper mapper;
	private final EvidenceAnchoring anchoring;

	public RecordQueryService(ContentRecordRepository records, ContentRecordFileRepository files,
			RecordsMapper mapper, EvidenceAnchoring anchoring) {
		this.records = records;
		this.files = files;
		this.mapper = mapper;
		this.anchoring = anchoring;
	}

	/**
	 * @param query busca no título e na URL, sem diferenciar maiúsculas; {@code %} e {@code _} são literais
	 * @param from só registros iniciados a partir deste instante
	 */
	@Transactional(readOnly = true)
	public RecordPageResponse list(UUID organizationId, int page, int size, RecordStatus status, String query, Instant from) {
		Specification<ContentRecord> filter = (root, criteria, builder) -> {
			List<Predicate> predicates = new ArrayList<>();
			predicates.add(builder.equal(root.get("organizationId"), organizationId));
			if (status != null) {
				predicates.add(builder.equal(root.get("status"), status));
			}
			if (query != null && !query.isBlank()) {
				String pattern = "%" + escapeLike(query.strip().toLowerCase(Locale.ROOT)) + "%";
				predicates.add(builder.or(builder.like(builder.lower(root.get("title")), pattern, ESCAPE),
						builder.like(builder.lower(root.get("url")), pattern, ESCAPE)));
			}
			if (from != null) {
				predicates.add(builder.greaterThanOrEqualTo(root.get("startedAt"), from));
			}
			return builder.and(predicates.toArray(Predicate[]::new));
		};
		Sort newestFirst = Sort.by(Sort.Order.desc("startedAt"), Sort.Order.desc("number"));
		return mapper.toPage(records.findAll(filter, PageRequest.of(page, size, newestFirst)));
	}

	@Transactional(readOnly = true)
	public RecordDetailsResponse details(UUID organizationId, String id) {
		ContentRecord record = records.findByIdAndOrganizationId(RecordIds.parse(id), organizationId)
			.orElseThrow(RecordNotFoundException::new);
		return mapper.toDetails(record, files.findByRecordIdOrderByPositionAsc(record.getId()),
				anchoring.find(AnchorSubject.record(record.getId())));
	}

	static String escapeLike(String value) {
		return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}

}
