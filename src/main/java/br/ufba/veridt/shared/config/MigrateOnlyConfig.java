package br.ufba.veridt.shared.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * {@code MIGRATE_ONLY=true}: aplica as migrations e encerra antes de a aplicação subir. Usado para preparar o banco
 * vazio que recebe uma organização de outra instalação (TEN-11): subir a aplicação criaria a organização antes da
 * importação.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "veridt.migration.only", havingValue = "true")
class MigrateOnlyConfig {

	private static final Logger log = LoggerFactory.getLogger(MigrateOnlyConfig.class);

	@Bean
	FlywayMigrationStrategy migrateAndExit() {
		return flyway -> {
			flyway.migrate();
			log.info("Migrations aplicadas; encerrando (veridt.migration.only).");
			// halt, e não exit: o contexto ainda está subindo, e os ganchos de encerramento esperariam por ele.
			Runtime.getRuntime().halt(0);
		};
	}

}
