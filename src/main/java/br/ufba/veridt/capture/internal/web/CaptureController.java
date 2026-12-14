package br.ufba.veridt.capture.internal.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import br.ufba.veridt.capture.internal.dto.CaptureResponse;
import br.ufba.veridt.capture.internal.dto.StartCaptureRequest;
import br.ufba.veridt.capture.internal.exception.ResponsibleUnavailableException;
import br.ufba.veridt.capture.internal.mapper.CaptureMapper;
import br.ufba.veridt.capture.internal.service.CaptureService;
import br.ufba.veridt.capture.internal.service.CaptureService.Outcome;
import br.ufba.veridt.shared.session.ResponsiblePerson;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Permission;
import br.ufba.veridt.shared.tenancy.RequiresPermission;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Captura de tela e gravação da navegação (CAP-02, CAP-04, CAP-07). A captura roda fora da requisição: o início
 * responde 202 e o estado se acompanha pelo {@code GET}. O cabeçalho {@code Idempotency-Key} é obrigatório: repetir o
 * pedido com a mesma chave devolve a mesma captura (200), sem nova cobrança. Só quem iniciou vê e controla a captura.
 */
@RestController
@RequestMapping("/api/captures")
@Validated
public class CaptureController {

	private final CaptureService captureService;
	private final CaptureMapper mapper;

	public CaptureController(CaptureService captureService, CaptureMapper mapper) {
		this.captureService = captureService;
		this.mapper = mapper;
	}

	@RequiresPermission(Permission.CRIAR_REGISTROS)
	@PostMapping
	public ResponseEntity<CaptureResponse> start(Authentication authentication, HttpServletRequest http,
			@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) @Pattern(regexp = "[A-Za-z0-9_-]+") String idempotencyKey,
			@Valid @RequestBody StartCaptureRequest request) {
		ResponsiblePerson responsible = ResponsiblePerson.of(http);
		if (responsible == null) {
			throw new ResponsibleUnavailableException();
		}
		Outcome outcome = captureService.start(OrganizationContext.require(), CaptureIds.user(authentication),
				responsible, request.type(), request.title(), request.url(), idempotencyKey);
		return ResponseEntity.status(outcome.created() ? HttpStatus.ACCEPTED : HttpStatus.OK)
			.body(mapper.toResponse(outcome.session()));
	}

	@RequiresPermission(Permission.CRIAR_REGISTROS)
	@GetMapping("/{id}")
	public CaptureResponse get(Authentication authentication, @PathVariable String id) {
		return mapper.toResponse(captureService.get(OrganizationContext.require(), CaptureIds.user(authentication),
				CaptureIds.parse(id)));
	}

	@RequiresPermission(Permission.CRIAR_REGISTROS)
	@PostMapping("/{id}/stop")
	public ResponseEntity<CaptureResponse> stop(Authentication authentication, @PathVariable String id) {
		return ResponseEntity.accepted()
			.body(mapper.toResponse(captureService.stop(OrganizationContext.require(), CaptureIds.user(authentication),
					CaptureIds.parse(id))));
	}

}
