package br.ufba.veridt.credits.internal.web;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import br.ufba.veridt.credits.internal.config.PaymentProperties;
import br.ufba.veridt.credits.internal.service.PaymentWebhookService;
import br.ufba.veridt.shared.tenancy.PermissionNotRequired;
import tools.jackson.databind.JsonNode;

/**
 * Notificações do Mercado Pago (CRE-05). Rota pública, sem sessão e fora do CSRF (configurado em
 * {@code SecurityConfig}); a autenticidade vem da assinatura {@code x-signature}. O Mercado Pago manda o tipo e o ID
 * na consulta ({@code ?type=payment&data.id=...}) e também no corpo; vale a consulta, que é o que entra na assinatura.
 */
@RestController
@PermissionNotRequired
@RequestMapping("/api/payments/webhook")
@ConditionalOnProperty(name = "veridt.payment.provider", havingValue = PaymentProperties.MERCADO_PAGO)
public class PaymentWebhookController {

	private final PaymentWebhookService webhook;

	public PaymentWebhookController(PaymentWebhookService webhook) {
		this.webhook = webhook;
	}

	@PostMapping("/mercadopago")
	public ResponseEntity<Void> mercadoPago(@RequestParam(name = "type", required = false) String type,
			@RequestParam(name = "data.id", required = false) String dataId,
			@RequestHeader(name = "x-signature", required = false) String signature,
			@RequestHeader(name = "x-request-id", required = false) String requestId,
			@RequestBody(required = false) JsonNode body) {
		String resolvedType = type != null ? type : body == null ? null : body.path("type").asString(null);
		String resolvedId = dataId != null ? dataId : body == null ? null : body.path("data").path("id").asString(null);
		webhook.handle(resolvedType, resolvedId, signature, requestId);
		return ResponseEntity.ok().build();
	}

}
