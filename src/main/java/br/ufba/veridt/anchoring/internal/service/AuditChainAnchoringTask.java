package br.ufba.veridt.anchoring.internal.service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import br.ufba.veridt.anchoring.AnchorKind;
import br.ufba.veridt.anchoring.AnchorProof;
import br.ufba.veridt.anchoring.AnchorSubject;
import br.ufba.veridt.anchoring.internal.audit.AnchoringAuditOperation;
import br.ufba.veridt.anchoring.internal.repository.AnchorRepository;
import br.ufba.veridt.anchoring.internal.repository.AuditChainReader;
import br.ufba.veridt.anchoring.internal.repository.AuditChainReader.Head;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.shared.audit.AuditStream;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Role;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * ANC-04 (ADR-0005, item 3): a cada {@code veridt.anchoring.audit-interval} pede a ancoragem da cabeça da cadeia de
 * auditoria de cada fluxo (instalação e organizações), e confere se as cabeças já ancoradas ainda batem com as linhas.
 * Quem recalcular a cadeia depois de uma ancoragem muda o hash da linha, e a divergência vai para a auditoria da
 * instalação como {@code VERIFICACAO_AUDITORIA} com {@code ANCORAGEM_DIVERGE:<fluxo>:<seq>}.
 */
@Component
public class AuditChainAnchoringTask {

	private static final Logger log = LoggerFactory.getLogger(AuditChainAnchoringTask.class);

	private final AuditChainReader chains;
	private final AnchorRepository anchors;
	private final AnchoringService anchoring;
	private final AuditLog auditLog;
	private final JsonMapper json;
	private final TransactionTemplate readOnly;

	public AuditChainAnchoringTask(AuditChainReader chains, AnchorRepository anchors, AnchoringService anchoring,
			AuditLog auditLog, JsonMapper json, PlatformTransactionManager transactionManager) {
		this.chains = chains;
		this.anchors = anchors;
		this.anchoring = anchoring;
		this.auditLog = auditLog;
		this.json = json;
		this.readOnly = new TransactionTemplate(transactionManager);
		this.readOnly.setReadOnly(true);
	}

	@Scheduled(fixedDelayString = "${veridt.anchoring.audit-interval}",
			initialDelayString = "${veridt.anchoring.audit-interval}")
	public void run() {
		for (Head head : readOnly.execute(status -> chains.heads())) {
			try {
				in(head.organizationId(), () -> {
					verify(head.organizationId());
					if (head.seq() > 0) {
						anchoring.request(head.organizationId(), subject(head.organizationId(), head.seq()),
								content(head));
					}
				});
			}
			catch (RuntimeException ex) {
				log.warn("Ancoragem da cadeia de auditoria falhou no fluxo {}", name(head.organizationId()), ex);
			}
		}
	}

	/** Divergências encontradas no fluxo (também gravadas na auditoria da instalação). */
	public List<Long> verify(UUID organizationId) {
		List<Long> diverging = new ArrayList<>();
		readOnly.executeWithoutResult(status -> {
			for (AnchorProof proof : anchors.anchored(AnchorKind.CADEIA_AUDITORIA)) {
				JsonNode evidence = json.readTree(proof.manifest()).path("evidencia");
				boolean sameStream = name(organizationId).equals(evidence.path("fluxo").asString());
				if (!sameStream) {
					continue;
				}
				long seq = evidence.path("seq").asLong();
				String anchoredHash = evidence.path("hash").asString();
				if (!chains.hashAt(organizationId, seq).map(anchoredHash::equals).orElse(false)) {
					diverging.add(seq);
				}
			}
		});
		for (Long seq : diverging) {
			log.warn("Cadeia da auditoria diverge da ancoragem no fluxo {}, posição {}", name(organizationId), seq);
			auditLog.recordFailure(AuditStream.installation(), AnchoringAuditOperation.VERIFICACAO_AUDITORIA, null,
					null, "ANCORAGEM_DIVERGE:" + name(organizationId) + ":" + seq);
		}
		return diverging;
	}

	/** Uma ancoragem por fluxo e posição: pedir de novo a mesma cabeça não muda nada. */
	static AnchorSubject subject(UUID organizationId, long seq) {
		String key = "auditoria:" + name(organizationId) + ":" + seq;
		return new AnchorSubject(AnchorKind.CADEIA_AUDITORIA, UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)));
	}

	private static Map<String, Object> content(Head head) {
		Map<String, Object> content = new LinkedHashMap<>();
		content.put("fluxo", name(head.organizationId()));
		content.put("seq", head.seq());
		content.put("hash", head.hash());
		return content;
	}

	private static String name(UUID organizationId) {
		return organizationId == null ? "INSTALACAO" : organizationId.toString();
	}

	private static void in(UUID organizationId, Runnable task) {
		OrganizationContext.runAs(
				organizationId == null ? null : new OrganizationContext(organizationId, Role.ADMINISTRADOR), task);
	}

}
