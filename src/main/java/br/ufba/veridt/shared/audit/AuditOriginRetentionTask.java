package br.ufba.veridt.shared.audit;

import java.time.Instant;
import java.util.UUID;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Apaga o IP e o user-agent dos eventos mais antigos que {@code veridt.audit.origin-retention} (AUD-03, P10), no fluxo
 * da instalação e no de cada organização, cada um com a sua organização definida (RLS, P16). A cadeia continua
 * verificando, porque só o compromisso entra nela. Registra {@code LIMPEZA_ORIGEM_AUDITORIA} com a contagem quando
 * apaga algo.
 */
@Component
public class AuditOriginRetentionTask {

	enum Operation implements AuditOperation {
		LIMPEZA_ORIGEM_AUDITORIA
	}

	private final AuditOriginService origins;
	private final AuditChainVerifier verifier;
	private final AuditLog auditLog;
	private final AuditProperties properties;

	public AuditOriginRetentionTask(AuditOriginService origins, AuditChainVerifier verifier, AuditLog auditLog,
			AuditProperties properties) {
		this.origins = origins;
		this.verifier = verifier;
		this.auditLog = auditLog;
		this.properties = properties;
	}

	@Scheduled(fixedDelayString = "${veridt.audit.origin-retention-interval}",
			initialDelayString = "${veridt.audit.origin-retention-interval}")
	public void purge() {
		purgeBefore(Instant.now().minus(properties.originRetention()));
	}

	/** @return quantas origens foram apagadas */
	public int purgeBefore(Instant limit) {
		int deleted = origins.deleteBefore(AuditStream.installation(), limit);
		for (UUID organizationId : verifier.organizationStreams()) {
			deleted += origins.deleteBefore(AuditStream.organization(organizationId), limit);
		}
		if (deleted > 0) {
			auditLog.recordSuccess(AuditStream.installation(), Operation.LIMPEZA_ORIGEM_AUDITORIA, null, null,
					"APAGADAS:" + deleted);
		}
		return deleted;
	}

}
