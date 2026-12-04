package br.ufba.veridt.shared.config;

import java.util.List;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.task.ThreadPoolTaskSchedulerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskDecorator;
import org.springframework.core.task.support.CompositeTaskDecorator;
import org.springframework.core.task.support.ContextPropagatingTaskDecorator;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import br.ufba.veridt.shared.audit.AuditContext;
import br.ufba.veridt.shared.audit.AuditContextTaskDecorator;
import br.ufba.veridt.shared.tenancy.OrganizationContextTaskDecorator;
import br.ufba.veridt.shared.tenancy.OrganizationContextTaskDecorator.Mode;

/**
 * Contextos que acompanham o trabalho fora da thread da requisição: auditoria (origem e ID de correlação) e organização
 * ativa.
 * <p>
 * O {@code notificationExecutor} não usa estes decoradores: o envio de e-mail não depende da organização.
 */
@Configuration(proxyBeanMethods = false)
public class TaskContextConfig {

	/**
	 * Decorador do executor padrão ({@code @Async} e listeners assíncronos do Modulith). Não é um bean
	 * {@link TaskDecorator}: o customizer do Spring Modulith observability troca o decorador do executor depois do
	 * builder do Boot e o descartaria. Este pós-processador roda depois de todos os customizers, antes de o executor
	 * ser inicializado, e mantém o decorador do Modulith (propagação do rastreamento do Micrometer) junto dos nossos.
	 */
	@Bean
	static BeanPostProcessor taskContextExecutorPostProcessor() {
		return new BeanPostProcessor() {

			@Override
			public Object postProcessBeforeInitialization(Object bean, String beanName) {
				if (!TaskExecutionAutoConfiguration.APPLICATION_TASK_EXECUTOR_BEAN_NAME.equals(beanName)) {
					return bean;
				}
				TaskDecorator decorator = new CompositeTaskDecorator(List.of(new ContextPropagatingTaskDecorator(),
						new AuditContextTaskDecorator(AuditContext.ASYNC_PROCESS),
						new OrganizationContextTaskDecorator(Mode.INHERIT)));
				if (bean instanceof ThreadPoolTaskExecutor executor) {
					executor.setTaskDecorator(decorator);
				}
				else if (bean instanceof SimpleAsyncTaskExecutor executor) {
					executor.setTaskDecorator(decorator);
				}
				return bean;
			}

		};
	}

	/** Cada execução agendada recebe um ID de correlação novo e começa sem organização. */
	@Bean
	ThreadPoolTaskSchedulerCustomizer taskContextSchedulerCustomizer() {
		return scheduler -> scheduler.setTaskDecorator(new CompositeTaskDecorator(
				List.of(new AuditContextTaskDecorator(AuditContext.SCHEDULED_TASK),
						new OrganizationContextTaskDecorator(Mode.NONE))));
	}

}
