package br.ufba.veridt.records.internal.web;

import java.io.IOException;
import java.time.OffsetDateTime;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import br.ufba.veridt.records.RecordStatus;
import br.ufba.veridt.records.internal.dto.RecordDetailsResponse;
import br.ufba.veridt.records.internal.dto.RecordPageResponse;
import br.ufba.veridt.records.internal.service.RecordExportService;
import br.ufba.veridt.records.internal.service.RecordQueryService;
import br.ufba.veridt.records.internal.service.RecordReportService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Permission;
import br.ufba.veridt.shared.tenancy.RequiresPermission;

/** Registros do usuário logado (REQ 12, 13 e 15). Registro de outro usuário responde 404, como um inexistente. */
@RestController
@RequestMapping("/api/records")
@Validated
public class RecordsController {

	private final RecordQueryService queries;
	private final RecordExportService exports;
	private final RecordReportService reports;

	public RecordsController(RecordQueryService queries, RecordExportService exports, RecordReportService reports) {
		this.queries = queries;
		this.exports = exports;
		this.reports = reports;
	}

	@RequiresPermission(Permission.CONSULTAR_REGISTROS)
	@GetMapping
	public RecordPageResponse list(@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "20") @Min(1) @Max(50) int size,
			@RequestParam(required = false) RecordStatus status,
			@RequestParam(required = false) @Size(max = 100) String q,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from) {
		return queries.list(OrganizationContext.require().organizationId(), page, size, status, q,
				from == null ? null : from.toInstant());
	}

	@RequiresPermission(Permission.CONSULTAR_REGISTROS)
	@GetMapping("/{id}")
	public RecordDetailsResponse details(@PathVariable String id) {
		return queries.details(OrganizationContext.require().organizationId(), id);
	}

	/** O ZIP é escrito direto na resposta, nesta thread, para manter o contexto de auditoria da requisição. */
	@RequiresPermission(Permission.EXPORTAR_REGISTROS)
	@GetMapping("/{id}/export")
	public void export(Authentication authentication, @PathVariable String id, HttpServletResponse response)
			throws IOException {
		exports.export(OrganizationContext.require().organizationId(), CurrentUser.id(authentication), id,
				fileName -> {
			response.setContentType("application/zip");
			response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
					ContentDisposition.attachment().filename(fileName).build().toString());
			return response.getOutputStream();
		});
	}

	/** REC-08: o relatório em PDF, guardado depois da ancoragem; antes dela, 409 {@code RELATORIO_PENDENTE}. */
	@RequiresPermission(Permission.EXPORTAR_REGISTROS)
	@GetMapping("/{id}/report")
	public void report(Authentication authentication, @PathVariable String id, HttpServletResponse response)
			throws IOException {
		reports.download(OrganizationContext.require().organizationId(), CurrentUser.id(authentication), id,
				fileName -> {
			response.setContentType("application/pdf");
			response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
					ContentDisposition.attachment().filename(fileName).build().toString());
			return response.getOutputStream();
		});
	}

}
