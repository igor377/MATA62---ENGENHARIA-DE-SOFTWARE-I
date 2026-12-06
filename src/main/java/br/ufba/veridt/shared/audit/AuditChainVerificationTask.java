package br.ufba.veridt.shared.audit;

import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Verifica periodicamente ({@code veridt.audit.verification-interval}) o fluxo da instalação e o de cada organização,
 * e se a gênese de cada organização aponta para um elo existente do fluxo da instalação (AUD-02). Uma quebra é gravada
 * no fluxo da instalação como falha de {@code VERIFICACAO_AUDITORIA}, com
 * {@code ELO_QUEBRADO:<INSTALACAO ou organização>:<seq>:<motivo>} no detalhe; uma verificação íntegra não grava nada,
 * para não encher a tabela. O administrador verifica a própria organização pela rota da AUD-02.
 */
@Component
public class AuditChainVerificationTask {

	private static final Logger log = LoggerFactory.getLogger(AuditChainVerificationTask.class);

	enum Operation implements AuditOperation {
		VERIFICACAO_AUDITORIA
	}

	private final AuditChainVerifier verifier;
	private final AuditLog auditLog;

	public AuditChainVerificationTask(AuditChainVerifier verifier, AuditLog auditLog) {
		this.verifier = verifier;
		this.auditLog = auditLog;
	}

	@Scheduled(fixedDelayString = "${veridt.audit.verification-interval}",
			initialDelayString = "${veridt.audit.verification-interval}")
	public void verify() {
		report(verifier.verify());
		for (UUID organizationId : verifier.organizationStreams()) {
			report(verifier.verify(AuditStream.organization(organizationId)));
			report(verifier.verifyGenesisLink(organizationId));
		}
	}

	private void report(Optional<AuditChainVerifier.ChainBreak> result) {
		result.ifPresent(chainBreak -> {
			String stream = chainBreak.organizationId() == null ? "INSTALACAO" : chainBreak.organizationId().toString();
			log.warn("Cadeia da auditoria quebrada no fluxo {}, posição {} ({})", stream, chainBreak.seq(),
					chainBreak.reason());
			auditLog.recordFailure(AuditStream.installation(), Operation.VERIFICACAO_AUDITORIA, null, null,
					"ELO_QUEBRADO:" + stream + ":" + chainBreak.seq() + ":" + chainBreak.reason());
		});
	}

}
