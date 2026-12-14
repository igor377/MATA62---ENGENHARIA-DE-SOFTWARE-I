package br.ufba.veridt.organization.internal.web;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import br.ufba.veridt.organization.internal.audit.OrganizationAuditOperation;
import br.ufba.veridt.organization.internal.dto.AuditVerificationResponse;
import br.ufba.veridt.shared.audit.AuditChainVerifier;
import br.ufba.veridt.shared.audit.AuditExporter;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.shared.audit.AuditStream;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Permission;
import br.ufba.veridt.shared.tenancy.RequiresPermission;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Auditoria da organização ativa (AUD-02, P12): o administrador verifica a cadeia da própria organização e a exporta,
 * sem dados de outras. A cadeia da instalação é verificada pela tarefa agendada.
 */
@RestController
@RequestMapping("/api/organizations/active/audit")
@RequiresPermission(Permission.GERIR_ORGANIZACAO)
public class AuditController {

	private final AuditChainVerifier verifier;
	private final AuditExporter exporter;
	private final AuditLog auditLog;

	public AuditController(AuditChainVerifier verifier, AuditExporter exporter, AuditLog auditLog) {
		this.verifier = verifier;
		this.exporter = exporter;
		this.auditLog = auditLog;
	}

	@GetMapping("/verification")
	public AuditVerificationResponse verify(Authentication authentication) {
		UUID organizationId = OrganizationContext.require().organizationId();
		Optional<AuditChainVerifier.ChainBreak> chainBreak = verifier.verify(AuditStream.organization(organizationId))
			.or(() -> verifier.verifyGenesisLink(organizationId));
		UUID userId = UUID.fromString(authentication.getName());
		if (chainBreak.isEmpty()) {
			auditLog.recordSuccess(OrganizationAuditOperation.VERIFICACAO_AUDITORIA, userId);
			return new AuditVerificationResponse(true, null, null);
		}
		AuditChainVerifier.ChainBreak found = chainBreak.get();
		auditLog.recordFailure(OrganizationAuditOperation.VERIFICACAO_AUDITORIA, userId,
				"ELO_QUEBRADO:" + found.seq() + ":" + found.reason());
		return new AuditVerificationResponse(false, found.seq(), found.reason().name());
	}

	/** NDJSON do fluxo da organização, escrito direto na resposta (mantém o contexto da requisição). */
	@GetMapping("/export")
	public void export(Authentication authentication, HttpServletResponse response) throws IOException {
		UUID organizationId = OrganizationContext.require().organizationId();
		auditLog.recordSuccess(OrganizationAuditOperation.EXPORTACAO_AUDITORIA, UUID.fromString(authentication.getName()));
		response.setContentType("application/x-ndjson");
		response.setCharacterEncoding("UTF-8");
		response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
				"attachment; filename=\"auditoria-" + organizationId + ".ndjson\"");
		exporter.export(organizationId, response.getOutputStream());
	}

}
