package br.ufba.veridt.shared.config;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.transaction.autoconfigure.TransactionManagerCustomizers;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

import br.ufba.veridt.shared.tenancy.OrganizationJpaDialect;

/**
 * Substitui o {@code transactionManager} do Boot por um igual (mesmos customizers) que informa a organização ativa
 * ao banco em cada transação (TEN-01). JPA, {@code JdbcTemplate}, Spring Session e Modulith usam este mesmo bean.
 */
@Configuration(proxyBeanMethods = false)
public class TransactionConfig {

	@Bean
	PlatformTransactionManager transactionManager(ObjectProvider<TransactionManagerCustomizers> customizers) {
		JpaTransactionManager transactionManager = new JpaTransactionManager() {

			/**
			 * Ao achar a {@code EntityManagerFactory}, o gerenciador copia o dialeto dela; por isso o nosso só pode ser
			 * aplicado depois.
			 */
			@Override
			public void afterPropertiesSet() {
				super.afterPropertiesSet();
				setJpaDialect(new OrganizationJpaDialect());
			}

		};
		customizers.ifAvailable(c -> c.customize(transactionManager));
		return transactionManager;
	}

}
