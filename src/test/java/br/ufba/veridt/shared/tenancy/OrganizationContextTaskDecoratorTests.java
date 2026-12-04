package br.ufba.veridt.shared.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import br.ufba.veridt.shared.tenancy.OrganizationContextTaskDecorator.Mode;

class OrganizationContextTaskDecoratorTests {

	private static final OrganizationContext ESCRITORIO = new OrganizationContext(UUID.randomUUID(), Role.CONSULTA);
	private static final OrganizationContext PESSOAL = new OrganizationContext(UUID.randomUUID(), Role.ADMINISTRADOR);

	@AfterEach
	void limpar() {
		OrganizationContext.clear();
	}

	@Test
	void trabalhoAssincronoLevaAOrganizacaoDeQuandoFoiSubmetido() {
		List<OrganizationContext> vistas = new ArrayList<>();
		OrganizationContext.set(ESCRITORIO);
		Runnable tarefa = new OrganizationContextTaskDecorator(Mode.INHERIT)
			.decorate(() -> vistas.add(OrganizationContext.current()));
		// A requisição termina (ou troca de organização) antes de a tarefa rodar.
		OrganizationContext.set(PESSOAL);

		tarefa.run();

		assertThat(vistas).containsExactly(ESCRITORIO);
		assertThat(OrganizationContext.current()).isEqualTo(PESSOAL);
	}

	@Test
	void trabalhoAssincronoSemOrganizacaoNaOrigemRodaSemNenhuma() {
		List<OrganizationContext> vistas = new ArrayList<>();
		Runnable tarefa = new OrganizationContextTaskDecorator(Mode.INHERIT)
			.decorate(() -> vistas.add(OrganizationContext.current()));
		OrganizationContext.set(PESSOAL);

		tarefa.run();

		assertThat(vistas).containsOnlyNulls().hasSize(1);
		assertThat(OrganizationContext.current()).isEqualTo(PESSOAL);
	}

	@Test
	void tarefaAgendadaComecaSemOrganizacaoMesmoComSobraNaThread() {
		List<OrganizationContext> vistas = new ArrayList<>();
		OrganizationContext.set(ESCRITORIO);
		Runnable tarefa = new OrganizationContextTaskDecorator(Mode.NONE)
			.decorate(() -> vistas.add(OrganizationContext.current()));

		tarefa.run();
		tarefa.run();

		assertThat(vistas).containsOnlyNulls().hasSize(2);
		assertThat(OrganizationContext.current()).isEqualTo(ESCRITORIO);
	}

	@Test
	void runAsECallAsAplicamERestauramMesmoComExcecao() {
		OrganizationContext.set(PESSOAL);

		assertThat(OrganizationContext.callAs(ESCRITORIO, OrganizationContext::current)).isEqualTo(ESCRITORIO);
		assertThat(OrganizationContext.current()).isEqualTo(PESSOAL);

		assertThatThrownBy(() -> OrganizationContext.runAs(ESCRITORIO, () -> {
			throw new IllegalStateException("falha na tarefa");
		})).hasMessage("falha na tarefa");
		assertThat(OrganizationContext.current()).isEqualTo(PESSOAL);

		OrganizationContext.runAs(null, () -> assertThat(OrganizationContext.current()).isNull());
		assertThat(OrganizationContext.current()).isEqualTo(PESSOAL);
	}

}
