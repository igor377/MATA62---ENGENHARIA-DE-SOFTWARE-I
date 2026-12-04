package br.ufba.veridt.shared.tenancy;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import br.ufba.veridt.TestcontainersConfiguration;

/** TEN-01: a organização ativa chega ao banco em cada transação, e só dentro dela. */
@SpringBootTest
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import(TestcontainersConfiguration.class)
class OrganizationTransactionTests {

	private static final String LER = "SELECT current_setting('" + OrganizationContext.DATABASE_SETTING + "', true)";

	private final JdbcTemplate jdbc;
	private final TransactionTemplate transacao;
	private final TransactionTemplate novaTransacao;
	private final TransactionTemplate somenteLeitura;

	OrganizationTransactionTests(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
		this.jdbc = jdbc;
		this.transacao = new TransactionTemplate(transactionManager);
		this.novaTransacao = new TransactionTemplate(transactionManager);
		this.novaTransacao.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.somenteLeitura = new TransactionTemplate(transactionManager);
		this.somenteLeitura.setReadOnly(true);
	}

	@AfterEach
	void limpar() {
		OrganizationContext.clear();
	}

	@Test
	void transacaoComOrganizacaoAtivaInformaAOrganizacaoAoBanco() {
		OrganizationContext escritorio = organizacao();

		String vista = OrganizationContext.callAs(escritorio, () -> transacao.execute(status -> ler()));

		assertThat(vista).isEqualTo(escritorio.organizationId().toString());
	}

	@Test
	void valorNaoSobraNaConexaoDepoisDaTransacao() {
		OrganizationContext escritorio = organizacao();
		OrganizationContext.set(escritorio);
		Integer conexaoDaTransacao = transacao.execute(status -> {
			assertThat(ler()).isEqualTo(escritorio.organizationId().toString());
			return pid();
		});

		// Fora da transação, mesmo com organização ativa na thread e na mesma conexão do pool.
		assertThat(pid()).isEqualTo(conexaoDaTransacao);
		assertThat(ler()).isNullOrEmpty();
		OrganizationContext.clear();
		assertThat(lerEm(transacao)).isNullOrEmpty();
	}

	@Test
	void transacaoSemOrganizacaoNaoDefineNada() {
		assertThat(lerEm(transacao)).isNullOrEmpty();
	}

	@Test
	void novaTransacaoESomenteLeituraTambemRecebem() {
		OrganizationContext escritorio = organizacao();
		OrganizationContext pessoal = organizacao();
		OrganizationContext.set(escritorio);

		String externa = transacao.execute(status -> {
			// Uma REQUIRES_NEW (como o recordFailure da auditoria) abre outra conexão e lê a organização da thread.
			String interna = OrganizationContext.callAs(pessoal, () -> novaTransacao.execute(s -> ler()));
			assertThat(interna).isEqualTo(pessoal.organizationId().toString());
			return ler();
		});

		assertThat(externa).isEqualTo(escritorio.organizationId().toString());
		assertThat(lerEm(somenteLeitura)).isEqualTo(escritorio.organizationId().toString());
	}

	private String ler() {
		return jdbc.queryForObject(LER, String.class);
	}

	private String lerEm(TransactionTemplate template) {
		return template.execute(status -> ler());
	}

	private Integer pid() {
		return jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
	}

	private static OrganizationContext organizacao() {
		return new OrganizationContext(UUID.randomUUID(), Role.ADMINISTRADOR);
	}

}
