package br.ufba.veridt.credits.internal.config;

import java.net.URI;
import java.time.Duration;
import java.time.Period;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * @param provider provedor de pagamento: {@code fake} (desenvolvimento e testes), {@code mercadopago} (compra online,
 * CRE-04) ou {@code contract} (créditos concedidos pelo administrador, IMP-02; exigido no modo dedicado)
 * @param simulationEnabled liga a rota que aprova ou recusa o próprio pedido sem provedor. Só para desenvolvimento:
 * qualquer usuário conseguiria se dar créditos
 * @param fakeReturnUrl página do frontend para onde o checkout falso leva, seguida do ID do pedido
 * @param pixValidity validade da cobrança Pix; o pedido Pix expira junto
 * @param checkoutValidity prazo para pagar um pedido de cartão (Checkout Pro) antes de a reconciliação o expirar
 * @param reconciliationInterval de quanto em quanto tempo os pedidos pendentes são conferidos no provedor (CRE-06)
 * @param billingRetention idade a partir da qual os dados de faturamento de um pedido são apagados (PRIV-01)
 * @param billingRetentionInterval de quanto em quanto tempo essa limpeza roda
 */
@Validated
@ConfigurationProperties("veridt.payment")
public record PaymentProperties(
		@DefaultValue(FAKE) @NotBlank @Pattern(regexp = FAKE + "|" + MERCADO_PAGO + "|" + CONTRACT) String provider,
		@DefaultValue("false") boolean simulationEnabled,
		@DefaultValue("http://localhost:3000/creditos/pagamento") @NotBlank String fakeReturnUrl,
		@DefaultValue("30m") @NotNull Duration pixValidity, @DefaultValue("24h") @NotNull Duration checkoutValidity,
		@DefaultValue("10m") @NotNull Duration reconciliationInterval,
		@DefaultValue("5y") @NotNull Period billingRetention,
		@DefaultValue("24h") @NotNull Duration billingRetentionInterval,
		@DefaultValue @Valid MercadoPago mercadopago) {

	public static final String FAKE = "fake";

	public static final String MERCADO_PAGO = "mercadopago";

	public static final String CONTRACT = "contract";

	public boolean contract() {
		return CONTRACT.equals(provider);
	}

	public boolean mercadoPago() {
		return MERCADO_PAGO.equals(provider);
	}

	/**
	 * Mercado Pago (P9). O token e o segredo são credenciais: ficam fora do {@code toString} e nunca vão para logs.
	 *
	 * @param baseUrl API do Mercado Pago (trocada pelo servidor simulado nos testes)
	 * @param accessToken credencial da conta (no sandbox, a do ambiente Teste)
	 * @param webhookSecret segredo da assinatura das notificações ({@code x-signature})
	 * @param notificationUrl endereço público do webhook, enviado em cada cobrança
	 * @param returnUrl página do frontend para onde o checkout leva de volta, seguida do ID do pedido
	 * @param timeout prazo de cada chamada ao Mercado Pago
	 * @param signatureTolerance diferença aceita entre o {@code ts} da notificação e o relógio da instalação
	 */
	public record MercadoPago(@DefaultValue("https://api.mercadopago.com") @NotNull URI baseUrl, String accessToken,
			String webhookSecret, String notificationUrl,
			@DefaultValue("http://localhost:3000/creditos/pagamento") @NotBlank String returnUrl,
			@DefaultValue("10s") @NotNull Duration timeout, @DefaultValue("5m") @NotNull Duration signatureTolerance) {

		@Override
		public String toString() {
			return "MercadoPago[baseUrl=" + baseUrl + ", notificationUrl=" + notificationUrl + "]";
		}

	}

}
