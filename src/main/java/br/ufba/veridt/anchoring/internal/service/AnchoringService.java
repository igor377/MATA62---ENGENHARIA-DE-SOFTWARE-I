package br.ufba.veridt.anchoring.internal.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.ufba.veridt.anchoring.AnchorProof;
import br.ufba.veridt.anchoring.AnchorSubject;
import br.ufba.veridt.anchoring.EvidenceAnchoring;
import br.ufba.veridt.anchoring.internal.config.InstallationIdentity;
import br.ufba.veridt.anchoring.internal.repository.AnchorRepository;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pedido e consulta da ancoragem. O pedido grava o manifesto como pendente na transação de quem pede e avisa o
 * processamento depois do commit ({@link AnchorRequested}); nada sai da instalação aqui.
 */
@Service
public class AnchoringService implements EvidenceAnchoring {

	/** Versão do formato do manifesto e da declaração; muda se os campos mudarem. */
	static final int FORMAT = 1;

	private final AnchorRepository repository;
	private final InstallationIdentity installation;
	private final JsonMapper json;
	private final ApplicationEventPublisher events;

	public AnchoringService(AnchorRepository repository, InstallationIdentity installation, JsonMapper json,
			ApplicationEventPublisher events) {
		this.repository = repository;
		this.installation = installation;
		this.json = json;
		this.events = events;
	}

	@Override
	@Transactional
	public void request(UUID organizationId, AnchorSubject subject, Object content) {
		Objects.requireNonNull(subject, "subject");
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		Map<String, Object> manifest = new LinkedHashMap<>();
		manifest.put("formato", FORMAT);
		manifest.put("tipo", subject.kind().name());
		manifest.put("referencia", subject.referenceId().toString());
		manifest.put("organizacao", organizationId == null ? null : organizationId.toString());
		manifest.put("instalacao", installation.id());
		manifest.put("certificadoInstalacaoSha256", installation.certificateSha256());
		manifest.put("versaoSoftware", installation.softwareVersion());
		manifest.put("solicitadaEm", now.toString());
		manifest.put("evidencia", content);
		byte[] bytes = json.writeValueAsBytes(manifest);
		UUID id = UUID.randomUUID();
		if (repository.insertIfAbsent(id, organizationId, subject, bytes, Hashes.sha256Hex(bytes), now)) {
			events.publishEvent(new AnchorRequested(organizationId, id));
		}
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<AnchorProof> find(AnchorSubject subject) {
		return repository.find(subject);
	}

	/** Ancoragem gravada como pendente; processada depois do commit de quem pediu. */
	public record AnchorRequested(UUID organizationId, UUID anchorId) {
	}

}
