package br.ufba.veridt.shared.audit;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuditProperties.class)
public class AuditConfig {

	@Bean
	ClientAddressResolver clientAddressResolver(AuditProperties properties) {
		return new ClientAddressResolver(properties.trustedProxies());
	}

	@Bean
	FilterRegistrationBean<RequestIdFilter> requestIdFilter(ClientAddressResolver addressResolver) {
		FilterRegistrationBean<RequestIdFilter> registration = new FilterRegistrationBean<>(
				new RequestIdFilter(addressResolver));
		registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
		return registration;
	}

}
