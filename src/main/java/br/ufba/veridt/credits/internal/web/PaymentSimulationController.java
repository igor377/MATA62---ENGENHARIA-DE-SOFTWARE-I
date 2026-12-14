package br.ufba.veridt.credits.internal.web;

import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import br.ufba.veridt.credits.internal.dto.PaymentResponse;
import br.ufba.veridt.credits.internal.dto.PaymentSimulationRequest;
import br.ufba.veridt.credits.internal.service.PaymentConfirmationService;
import jakarta.validation.Valid;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Permission;
import br.ufba.veridt.shared.tenancy.RequiresPermission;

/**
 * Só para desenvolvimento, enquanto não há provedor: aprova ou recusa um pedido da organização ativa pelo mesmo serviço que o
 * webhook usará. Só existe com {@code veridt.payment.simulation-enabled=true}; nunca ligue em produção, porque
 * qualquer usuário conseguiria se dar créditos.
 */
@RestController
@RequestMapping("/api/credits/payments")
@ConditionalOnProperty(name = "veridt.payment.simulation-enabled", havingValue = "true")
public class PaymentSimulationController {

	private final PaymentConfirmationService confirmationService;

	public PaymentSimulationController(PaymentConfirmationService confirmationService) {
		this.confirmationService = confirmationService;
	}

	@RequiresPermission(Permission.COMPRAR_CREDITOS)
	@PostMapping("/{id}/simulation")
	public PaymentResponse simulate(@PathVariable UUID id,
			@Valid @RequestBody PaymentSimulationRequest request) {
		return confirmationService.simulate(OrganizationContext.require().organizationId(), id,
				request.approved());
	}

}
