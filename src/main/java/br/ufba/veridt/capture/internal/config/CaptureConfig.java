package br.ufba.veridt.capture.internal.config;

import java.net.InetAddress;
import java.util.List;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.support.CompositeTaskDecorator;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import br.ufba.veridt.capture.internal.engine.CaptureEngine;
import br.ufba.veridt.capture.internal.engine.FakeCaptureEngine;
import br.ufba.veridt.capture.internal.engine.PlaywrightCaptureEngine;
import br.ufba.veridt.capture.internal.security.UrlGuard;
import br.ufba.veridt.shared.audit.AuditContextTaskDecorator;
import br.ufba.veridt.shared.tenancy.OrganizationContextTaskDecorator;
import br.ufba.veridt.shared.tenancy.OrganizationContextTaskDecorator.Mode;
import br.ufba.veridt.shared.tenancy.TenancyProperties;

/**
 * Configuração da captura. Combinações perigosas impedem a subida (IMP-01, ADR-0006): numa instalação dedicada não
 * existe motor falso (evidência inventada) nem acesso à rede interna pelo navegador.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ CaptureProperties.class, TenancyProperties.class })
public class CaptureConfig {

	/** Nome do processo nos registros de auditoria gravados pela thread da captura sem requisição. */
	static final String CAPTURE_PROCESS = "CAPTURA";

	CaptureConfig(CaptureProperties capture, TenancyProperties tenancy) {
		if (!tenancy.dedicated()) {
			return;
		}
		if (capture.engine() == CaptureProperties.Engine.FAKE) {
			throw new IllegalStateException("veridt.capture.engine=fake não pode ser usado no modo dedicado");
		}
		if (capture.allowPrivateNetworks()) {
			throw new IllegalStateException(
					"veridt.capture.allow-private-networks não pode ser ligado no modo dedicado");
		}
	}

	@Bean
	UrlGuard.HostResolver captureHostResolver() {
		return InetAddress::getAllByName;
	}

	@Bean
	CaptureEngine captureEngine(CaptureProperties properties) {
		return switch (properties.engine()) {
			case FAKE -> new FakeCaptureEngine();
			case PLAYWRIGHT -> new PlaywrightCaptureEngine(properties);
		};
	}

	/**
	 * Uma thread por captura em execução. A fila fica vazia: a vaga é reservada antes ({@code CaptureRegistry}), então
	 * uma tarefa recusada aqui é erro de configuração, não espera. As tarefas herdam a organização e a origem de quem
	 * iniciou a captura.
	 */
	@Bean
	ThreadPoolTaskExecutor captureExecutor(CaptureProperties properties) {
		ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
		executor.setThreadNamePrefix("captura-");
		executor.setCorePoolSize(properties.maxConcurrent());
		executor.setMaxPoolSize(properties.maxConcurrent());
		executor.setQueueCapacity(0);
		executor.setTaskDecorator(new CompositeTaskDecorator(List.of(new AuditContextTaskDecorator(CAPTURE_PROCESS),
				new OrganizationContextTaskDecorator(Mode.INHERIT))));
		executor.setWaitForTasksToCompleteOnShutdown(false);
		return executor;
	}

}
