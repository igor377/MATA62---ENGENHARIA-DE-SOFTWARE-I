package br.ufba.veridt.anchoring.internal.service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import br.ufba.veridt.anchoring.EvidenceAnchored;
import br.ufba.veridt.anchoring.internal.audit.AnchoringAuditOperation;
import br.ufba.veridt.anchoring.internal.config.AnchoringProperties;
import br.ufba.veridt.anchoring.internal.config.InstallationIdentity;
import br.ufba.veridt.anchoring.internal.exception.AnchoringRefusedException;
import br.ufba.veridt.anchoring.internal.exception.AnchoringUnavailableException;
import br.ufba.veridt.anchoring.internal.repository.AnchorRepository;
import br.ufba.veridt.anchoring.internal.repository.AnchorRepository.Claim;
import br.ufba.veridt.anchoring.internal.repository.AnchorRepository.Proofs;
import br.ufba.veridt.anchoring.internal.signer.SignatureResult;
import br.ufba.veridt.anchoring.internal.signer.VeridtSigner;
import br.ufba.veridt.anchoring.internal.tsa.TimestampAuthority;
import br.ufba.veridt.anchoring.internal.tsa.TimestampResult;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.shared.audit.AuditStream;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Role;
import tools.jackson.databind.json.JsonMapper;

/**
 * Uma tentativa de ancoragem: carimbo do tempo sobre o hash do manifesto, depois a assinatura da Veridt sobre a
 * declaração que junta o hash, o carimbo, a instalação, a versão e a organização (ADR-0005, itens 1 e 2). As chamadas
 * externas acontecem fora de transação; o banco só é tocado para reservar a ancoragem e para gravar o resultado.
 * Falhou: a ancoragem continua pendente e volta com espera crescente, sem limite de tentativas (item 7).
 */
@Service
public class AnchorProcessor {

	private static final Logger log = LoggerFactory.getLogger(AnchorProcessor.class);

	private final AnchorRepository repository;
	private final TimestampAuthority tsa;
	private final VeridtSigner signer;
	private final InstallationIdentity installation;
	private final AnchoringProperties properties;
	private final AuditLog auditLog;
	private final ApplicationEventPublisher events;
	private final JsonMapper json;
	private final TransactionTemplate transaction;

	public AnchorProcessor(AnchorRepository repository, TimestampAuthority tsa, VeridtSigner signer,
			InstallationIdentity installation, AnchoringProperties properties, AuditLog auditLog,
			ApplicationEventPublisher events, JsonMapper json, PlatformTransactionManager transactionManager) {
		this.repository = repository;
		this.tsa = tsa;
		this.signer = signer;
		this.installation = installation;
		this.properties = properties;
		this.auditLog = auditLog;
		this.events = events;
		this.json = json;
		this.transaction = new TransactionTemplate(transactionManager);
	}

	/**
	 * @param organizationId organização da ancoragem (nula para a cadeia de auditoria da instalação)
	 * @return {@code true} se esta tentativa concluiu a ancoragem
	 */
	public boolean process(UUID organizationId, UUID anchorId) {
		Optional<Claim> reserved = in(organizationId,
				() -> transaction.execute(status -> repository.claim(anchorId, Instant.now().plus(lease()))));
		if (reserved.isEmpty()) {
			return false;
		}
		Claim claim = reserved.get();
		try {
			TimestampResult timestamp = tsa.timestamp(HexFormat.of().parseHex(claim.sha256()));
			byte[] declaration = declaration(claim, timestamp);
			SignatureResult signature = signer.sign(declaration);
			Proofs proofs = new Proofs(timestamp.token(), timestamp.time(), timestamp.authority(),
					timestamp.certificatesPem(), declaration, signature.signature(), signature.certificatesPem());
			return Boolean.TRUE.equals(in(organizationId, () -> transaction.execute(status -> {
				if (!repository.complete(claim.id(), proofs, Instant.now())) {
					return false;
				}
				auditLog.recordSuccess(stream(organizationId), AnchoringAuditOperation.EVIDENCIA_ANCORADA, null,
						claim.subject().referenceId(), claim.subject().kind().name());
				events.publishEvent(new EvidenceAnchored(organizationId, claim.subject()));
				return true;
			})));
		}
		catch (AnchoringRefusedException ex) {
			log.warn("Ancoragem {} recusada pelo serviço externo: {}", claim.id(), ex.code());
			fail(claim, ex.code(), properties.maxBackoff());
			in(organizationId, () -> {
				auditLog.recordFailure(stream(organizationId), AnchoringAuditOperation.ANCORAGEM_RECUSADA, null,
						claim.subject().referenceId(), ex.code());
				return null;
			});
		}
		catch (AnchoringUnavailableException ex) {
			log.warn("Ancoragem {} pendente, tentativa {}: {}", claim.id(), claim.attempts() + 1, ex.code());
			fail(claim, ex.code(), backoff(claim.attempts()));
		}
		catch (RuntimeException ex) {
			log.error("Ancoragem {} falhou por erro interno", claim.id(), ex);
			fail(claim, "ERRO_INTERNO", backoff(claim.attempts()));
		}
		return false;
	}

	/** O que a Veridt assina: liga o manifesto ao carimbo e diz quem pediu. */
	private byte[] declaration(Claim claim, TimestampResult timestamp) {
		Map<String, Object> declaration = new LinkedHashMap<>();
		declaration.put("formato", AnchoringService.FORMAT);
		declaration.put("tipo", claim.subject().kind().name());
		declaration.put("referencia", claim.subject().referenceId().toString());
		declaration.put("organizacao", claim.organizationId() == null ? null : claim.organizationId().toString());
		declaration.put("instalacao", installation.id());
		declaration.put("certificadoInstalacaoSha256", installation.certificateSha256());
		declaration.put("versaoSoftware", installation.softwareVersion());
		declaration.put("manifestoSha256", claim.sha256());
		declaration.put("carimboSha256", Hashes.sha256Hex(timestamp.token()));
		declaration.put("carimboEm", timestamp.time().truncatedTo(ChronoUnit.MILLIS).toString());
		declaration.put("autoridadeCarimbo", timestamp.authority());
		return json.writeValueAsBytes(declaration);
	}

	private void fail(Claim claim, String code, Duration wait) {
		in(claim.organizationId(), () -> transaction.execute(status -> {
			repository.fail(claim.id(), code, Instant.now().plus(wait));
			return null;
		}));
	}

	/** Dobra a cada tentativa, a partir do intervalo das rodadas, até a espera máxima. */
	Duration backoff(int attempts) {
		Duration wait = properties.retryInterval().multipliedBy(1L << Math.min(attempts, 16));
		return wait.compareTo(properties.maxBackoff()) > 0 ? properties.maxBackoff() : wait;
	}

	/** Prazo da reserva: as duas chamadas externas e uma folga. */
	private Duration lease() {
		return properties.tsa().timeout().plus(properties.signer().timeout()).plusMinutes(1);
	}

	private static AuditStream stream(UUID organizationId) {
		return organizationId == null ? AuditStream.installation() : AuditStream.organization(organizationId);
	}

	private static <T> T in(UUID organizationId, Supplier<T> task) {
		return OrganizationContext.callAs(
				organizationId == null ? null : new OrganizationContext(organizationId, Role.ADMINISTRADOR), task);
	}

}
