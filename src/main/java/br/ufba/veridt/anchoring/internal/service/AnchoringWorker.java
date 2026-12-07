package br.ufba.veridt.anchoring.internal.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import br.ufba.veridt.anchoring.internal.config.AnchoringProperties;
import br.ufba.veridt.anchoring.internal.repository.AnchorRepository;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.OrganizationTasks;

/**
 * Tenta de novo as ancoragens pendentes a cada {@code veridt.anchoring.retry-interval}: as que o processamento logo
 * após o commit não conseguiu (serviço fora do ar, instalação sem rede) e as que ficaram de uma subida anterior. Lê as
 * pendentes de cada organização na transação dela (RLS, P16) e chama os serviços externos fora dela.
 */
@Component
public class AnchoringWorker {

	private final AnchorRepository repository;
	private final AnchorProcessor processor;
	private final OrganizationTasks organizations;
	private final AnchoringProperties properties;
	private final TransactionTemplate transaction;

	public AnchoringWorker(AnchorRepository repository, AnchorProcessor processor, OrganizationTasks organizations,
			AnchoringProperties properties, PlatformTransactionManager transactionManager) {
		this.repository = repository;
		this.processor = processor;
		this.organizations = organizations;
		this.properties = properties;
		this.transaction = new TransactionTemplate(transactionManager);
	}

	@Scheduled(fixedDelayString = "${veridt.anchoring.retry-interval}",
			initialDelayString = "${veridt.anchoring.retry-interval}")
	public void retryPending() {
		Map<UUID, List<UUID>> due = new LinkedHashMap<>();
		// Fluxo da instalação: sem organização no contexto.
		List<UUID> installation = OrganizationContext.callAs(null,
				() -> transaction.execute(status -> repository.due(properties.batchSize())));
		organizations.forEachOrganization(
				organizationId -> due.put(organizationId, new ArrayList<>(repository.due(properties.batchSize()))));
		installation.forEach(id -> processor.process(null, id));
		due.forEach((organizationId, ids) -> ids.forEach(id -> processor.process(organizationId, id)));
	}

}
