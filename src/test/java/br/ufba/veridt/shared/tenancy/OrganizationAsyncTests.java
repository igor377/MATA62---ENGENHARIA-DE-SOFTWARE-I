package br.ufba.veridt.shared.tenancy;

import static br.ufba.veridt.shared.tenancy.TenancyTestData.logado;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.Async;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import br.ufba.veridt.TestcontainersConfiguration;
import br.ufba.veridt.shared.audit.AuditContext;

/** ORG-04: trabalho assíncrono iniciado por uma requisição recebe a organização ativa dela (e o contexto de auditoria). */
@SpringBootTest
@AutoConfigureMockMvc
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import({ TestcontainersConfiguration.class, TenancyTestData.TodosAdministradores.class,
		OrganizationAsyncTests.Rota.class })
class OrganizationAsyncTests {

	/** O que o trabalho assíncrono enxergou na thread dele. */
	record Visto(OrganizationContext organization, AuditContext audit, String thread) {
	}

	static class TrabalhoAssincrono {

		@Async("applicationTaskExecutor")
		public CompletableFuture<Visto> executar() {
			return CompletableFuture.completedFuture(
					new Visto(OrganizationContext.current(), AuditContext.current(), Thread.currentThread().getName()));
		}

	}

	@TestConfiguration(proxyBeanMethods = false)
	static class Rota {

		@Bean
		TrabalhoAssincrono trabalhoAssincrono() {
			return new TrabalhoAssincrono();
		}

		@Bean
		Controlador controlador(TrabalhoAssincrono trabalho, Resultado resultado) {
			return new Controlador(trabalho, resultado);
		}

		@Bean
		Resultado resultado() {
			return new Resultado();
		}

	}

	static class Resultado {

		final AtomicReference<OrganizationContext> naRequisicao = new AtomicReference<>();
		final AtomicReference<CompletableFuture<Visto>> noAssincrono = new AtomicReference<>();

	}

	@RestController
	static class Controlador {

		private final TrabalhoAssincrono trabalho;
		private final Resultado resultado;

		Controlador(TrabalhoAssincrono trabalho, Resultado resultado) {
			this.trabalho = trabalho;
			this.resultado = resultado;
		}

		@GetMapping("/teste/organizacao-assincrona")
		void disparar() {
			resultado.naRequisicao.set(OrganizationContext.current());
			resultado.noAssincrono.set(trabalho.executar());
		}

	}

	private final MockMvc mvc;
	private final Resultado resultado;

	OrganizationAsyncTests(MockMvc mvc, Resultado resultado) {
		this.mvc = mvc;
		this.resultado = resultado;
	}

	@BeforeEach
	void limpar() {
		resultado.naRequisicao.set(null);
		resultado.noAssincrono.set(null);
	}

	@Test
	void trabalhoAssincronoRecebeAOrganizacaoAtivaDaRequisicao() throws Exception {
		UUID requestId = UUID.randomUUID();

		mvc.perform(get("/teste/organizacao-assincrona").with(logado(UUID.randomUUID()))
			.header("X-Request-ID", requestId.toString())).andExpect(status().isOk());

		Visto visto = resultado.noAssincrono.get().get(10, TimeUnit.SECONDS);
		assertThat(resultado.naRequisicao.get()).isNotNull();
		assertThat(visto.organization()).as("visto no assíncrono: %s", visto).isEqualTo(resultado.naRequisicao.get());
		assertThat(visto.organization().role()).isEqualTo(Role.ADMINISTRADOR);
		// O decorador composto aplica também o contexto de auditoria.
		assertThat(visto.audit().requestId()).isEqualTo(requestId);
		assertThat(visto.thread()).isNotEqualTo(Thread.currentThread().getName());
	}

	@Test
	void semLoginOTrabalhoAssincronoRodaSemOrganizacao() throws Exception {
		mvc.perform(get("/teste/organizacao-assincrona")).andExpect(status().isUnauthorized());

		assertThat(resultado.noAssincrono.get()).isNull();
	}

}
