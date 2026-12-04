package br.ufba.veridt.credits.internal.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import br.ufba.veridt.shared.tenancy.TenancyProperties;

/**
 * Configuração de créditos. Combinações perigosas impedem a subida (IMP-01, ADR-0006): a rota de simulação deixa
 * qualquer usuário se dar créditos, então só existe com o provedor falso e fora da instalação dedicada.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ PaymentProperties.class, TenancyProperties.class })
public class CreditsConfig {

	CreditsConfig(PaymentProperties payment, TenancyProperties tenancy) {
		if (!payment.simulationEnabled()) {
			return;
		}
		if (!"fake".equals(payment.provider())) {
			throw new IllegalStateException(
					"veridt.payment.simulation-enabled só pode ser ligado com veridt.payment.provider=fake");
		}
		if (tenancy.dedicated()) {
			throw new IllegalStateException("veridt.payment.simulation-enabled não pode ser ligado no modo dedicado");
		}
	}

}
