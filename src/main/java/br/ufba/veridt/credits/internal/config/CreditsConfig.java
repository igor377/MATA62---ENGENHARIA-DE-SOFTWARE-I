package br.ufba.veridt.credits.internal.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import br.ufba.veridt.shared.tenancy.TenancyProperties;

/**
 * Configuração de créditos. Combinações perigosas impedem a subida (IMP-01, ADR-0006):
 * <ul>
 * <li>a rota de simulação deixa qualquer usuário se dar créditos, então só existe com o provedor falso e fora da
 * instalação dedicada;</li>
 * <li>a instalação dedicada usa créditos por contrato (P19) e o modo compartilhado nunca os usa: no compartilhado, um
 * administrador de escritório se daria créditos sem pagar;</li>
 * <li>o Mercado Pago precisa da credencial, do segredo do webhook e do endereço público do webhook.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ PaymentProperties.class, TenancyProperties.class })
public class CreditsConfig {

	CreditsConfig(PaymentProperties payment, TenancyProperties tenancy) {
		if (tenancy.dedicated() && !payment.contract()) {
			throw new IllegalStateException("O modo dedicado exige veridt.payment.provider=contract");
		}
		if (!tenancy.dedicated() && payment.contract()) {
			throw new IllegalStateException("veridt.payment.provider=contract só é permitido no modo dedicado");
		}
		if (payment.mercadoPago()) {
			PaymentProperties.MercadoPago mercadoPago = payment.mercadopago();
			if (blank(mercadoPago.accessToken()) || blank(mercadoPago.webhookSecret())
					|| blank(mercadoPago.notificationUrl())) {
				throw new IllegalStateException("O Mercado Pago precisa de veridt.payment.mercadopago.access-token, "
						+ "webhook-secret e notification-url");
			}
		}
		if (!payment.simulationEnabled()) {
			return;
		}
		if (!PaymentProperties.FAKE.equals(payment.provider())) {
			throw new IllegalStateException(
					"veridt.payment.simulation-enabled só pode ser ligado com veridt.payment.provider=fake");
		}
		if (tenancy.dedicated()) {
			throw new IllegalStateException("veridt.payment.simulation-enabled não pode ser ligado no modo dedicado");
		}
	}

	private static boolean blank(String value) {
		return value == null || value.isBlank();
	}

}
