package br.ufba.veridt.shared.tenancy;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Grava o modo da instalação no primeiro uso do banco e, nas subidas seguintes, impede subir com outro modo ou outra
 * organização dedicada (TEN-10, IMP-01). Trocar de modo é um procedimento à parte (TEN-11), não uma mudança de
 * configuração. Roda ao ser criado, antes de o servidor aceitar requisições; quem depende do modo gravado (a criação da
 * organização dedicada) injeta este bean.
 */
@Component
@EnableConfigurationProperties(TenancyProperties.class)
public class InstallationModeGuard implements InitializingBean {

	private final TenancyProperties properties;
	private final JdbcTemplate jdbc;
	private final TransactionTemplate transaction;

	public InstallationModeGuard(TenancyProperties properties, JdbcTemplate jdbc,
			PlatformTransactionManager transactionManager) {
		this.properties = properties;
		this.jdbc = jdbc;
		this.transaction = new TransactionTemplate(transactionManager);
	}

	@Override
	public void afterPropertiesSet() {
		verify();
	}

	/** Grava o modo se o banco ainda não tiver um, ou confere com o gravado. */
	public void verify() {
		String mode = properties.mode().databaseValue();
		UUID organization = properties.dedicated() ? properties.installation().organizationId() : null;
		transaction.executeWithoutResult(status -> {
			jdbc.update("""
					INSERT INTO instalacao (modo, organizacao_instalacao, registrada_em) VALUES (?, ?, now())
					ON CONFLICT (id) DO NOTHING
					""", mode, organization);
			List<Map<String, Object>> rows = jdbc.queryForList("SELECT modo, organizacao_instalacao FROM instalacao");
			Map<String, Object> recorded = rows.getFirst();
			if (!mode.equals(recorded.get("modo")) || !Objects.equals(organization, recorded.get("organizacao_instalacao"))) {
				throw new IllegalStateException("A instalação foi criada no modo " + recorded.get("modo")
						+ (recorded.get("organizacao_instalacao") == null ? "" : " com a organização " + recorded.get("organizacao_instalacao"))
						+ " e está configurada como " + mode + (organization == null ? "" : " com a organização " + organization)
						+ ". Trocar o modo é um procedimento de migração (TEN-11), não uma mudança de configuração.");
			}
		});
	}

}
