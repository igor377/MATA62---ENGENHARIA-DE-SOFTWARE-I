package br.ufba.veridt.records.internal.listener;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import br.ufba.veridt.anchoring.AnchorKind;
import br.ufba.veridt.anchoring.EvidenceAnchored;
import br.ufba.veridt.records.internal.service.RecordReportService;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Role;

/**
 * Registro ancorado: gera o relatório (REC-04). Assíncrono e registrado no Modulith: se falhar, a publicação fica
 * pendente e é refeita no próximo reinício; a rota do relatório também gera sob demanda se ele ainda faltar.
 * <p>
 * Não é {@code @ApplicationModuleListener} porque aquele abre a transação antes de a organização entrar no contexto,
 * e o RLS não mostraria nada: aqui cada transação do serviço é aberta já dentro da organização do registro.
 */
@Component
class EvidenceAnchoredListener {

	private final RecordReportService reports;

	EvidenceAnchoredListener(RecordReportService reports) {
		this.reports = reports;
	}

	@Async("applicationTaskExecutor")
	@TransactionalEventListener
	void on(EvidenceAnchored event) {
		if (event.subject().kind() != AnchorKind.REGISTRO || event.organizationId() == null) {
			return;
		}
		OrganizationContext.runAs(new OrganizationContext(event.organizationId(), Role.ADMINISTRADOR),
				() -> reports.generate(event.organizationId(), event.subject().referenceId()));
	}

}
