package br.ufba.veridt.capture.internal.listener;

import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import br.ufba.veridt.capture.internal.service.CaptureSteps;
import br.ufba.veridt.shared.tenancy.OrganizationTasks;

/**
 * Recuperação após falha (CAP-05): na subida, nenhuma captura ainda está rodando, então toda sessão em andamento é de
 * um processo que caiu. Cada uma vira {@code INTERROMPIDA}, o registro fica com as partes já salvas e só o bloco em
 * andamento é estornado (P4). Uma organização por transação (RLS, P16). Vale para instalação de instância única.
 */
@Component
class CaptureRecoveryListener {

	private static final Logger log = LoggerFactory.getLogger(CaptureRecoveryListener.class);

	private final OrganizationTasks organizations;
	private final CaptureSteps steps;

	CaptureRecoveryListener(OrganizationTasks organizations, CaptureSteps steps) {
		this.organizations = organizations;
		this.steps = steps;
	}

	@EventListener(ApplicationReadyEvent.class)
	void recover() {
		List<UUID> failed = organizations.forEachOrganization(steps::recoverOrganization);
		if (!failed.isEmpty()) {
			log.error("Recuperação de capturas falhou em {} organizações; tenta de novo na próxima subida",
					failed.size());
		}
	}

}
