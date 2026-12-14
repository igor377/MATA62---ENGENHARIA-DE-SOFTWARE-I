package br.ufba.veridt.credits.internal.web;

import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import br.ufba.veridt.credits.internal.config.PaymentProperties;
import br.ufba.veridt.credits.internal.dto.ContractGrantRequest;
import br.ufba.veridt.credits.internal.dto.ContractGrantResponse;
import br.ufba.veridt.credits.internal.service.ContractCreditService;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Permission;
import br.ufba.veridt.shared.tenancy.RequiresPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Concessão de créditos por contrato (IMP-02), só na instalação com {@code veridt.payment.provider=contract}. Conceder
 * é do administrador; consultar, de quem vê os créditos. O cabeçalho {@code Idempotency-Key} é obrigatório.
 */
@RestController
@RequestMapping("/api/credits/grants")
@Validated
@ConditionalOnProperty(name = "veridt.payment.provider", havingValue = PaymentProperties.CONTRACT)
public class ContractCreditsController {

	private final ContractCreditService service;

	public ContractCreditsController(ContractCreditService service) {
		this.service = service;
	}

	@RequiresPermission(Permission.GERIR_ORGANIZACAO)
	@PostMapping
	public ResponseEntity<ContractGrantResponse> grant(Authentication authentication,
			@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) @Pattern(regexp = "[A-Za-z0-9_-]+") String idempotencyKey,
			@Valid @RequestBody ContractGrantRequest request) {
		ContractCreditService.GrantResult result = service.grant(OrganizationContext.require().organizationId(),
				CurrentUser.id(authentication), idempotencyKey, request);
		return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.grant());
	}

	@RequiresPermission(Permission.CONSULTAR_CREDITOS)
	@GetMapping
	public List<ContractGrantResponse> latest() {
		return service.latest(OrganizationContext.require().organizationId());
	}

}
