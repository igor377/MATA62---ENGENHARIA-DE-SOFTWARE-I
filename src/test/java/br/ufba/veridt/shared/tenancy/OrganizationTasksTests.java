package br.ufba.veridt.shared.tenancy;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;

import br.ufba.veridt.TestcontainersConfiguration;

/** TEN-08: tarefas que passam por todas as organizações, uma transação por organização, sob o RLS. */
@SpringBootTest
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import(TestcontainersConfiguration.class)
class OrganizationTasksTests {

	private final OrganizationTasks tasks;
	private final JdbcTemplate app;
	private final JdbcTemplate dono;

	OrganizationTasksTests(OrganizationTasks tasks, JdbcTemplate app,
			@Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate dono) {
		this.tasks = tasks;
		this.app = app;
		this.dono = dono;
	}

	@Test
	void cadaOrganizacaoRodaNaSuaTransacaoEEnxergaSoOsProprioDados() {
		UUID a = organizacaoComSaldo(3);
		UUID b = organizacaoComSaldo(7);
		Map<UUID, List<Integer>> vistos = new HashMap<>();

		List<UUID> falhas = tasks.forEachOrganization(org -> {
			assertThat(OrganizationContext.current().organizationId()).isEqualTo(org);
			vistos.put(org, app.queryForList("SELECT saldo FROM saldo_organizacao", Integer.class));
		});

		assertThat(falhas).isEmpty();
		assertThat(vistos.get(a)).containsExactly(3);
		assertThat(vistos.get(b)).containsExactly(7);
	}

	@Test
	void falhaNumaOrganizacaoDesfazSoElaERestauraOContexto() {
		UUID a = organizacaoComSaldo(3);
		UUID b = organizacaoComSaldo(7);
		OrganizationContext anterior = new OrganizationContext(UUID.randomUUID(), Role.CONSULTA);

		List<UUID> falhas = OrganizationContext.callAs(anterior, () -> {
			List<UUID> resultado = tasks.forEachOrganization(org -> {
				app.update("UPDATE saldo_organizacao SET saldo = saldo + 1");
				if (org.equals(a)) {
					throw new IllegalStateException("falha de teste");
				}
			});
			assertThat(OrganizationContext.current()).isEqualTo(anterior);
			return resultado;
		});

		assertThat(falhas).containsExactly(a);
		assertThat(saldo(a)).isEqualTo(3);
		assertThat(saldo(b)).isEqualTo(8);
	}

	private UUID organizacaoComSaldo(int saldo) {
		UUID id = UUID.randomUUID();
		// O escritório precisa de um administrador no commit (V9): organização e membro na mesma transação.
		TestcontainersConfiguration.transacaoDoDono(dono).executeWithoutResult(status -> {
			UUID admin = UUID.randomUUID();
			dono.update("INSERT INTO usuario (id, nome_completo, email, senha_hash, cpf, tipo, criado_em) "
					+ "VALUES (?, 'Teste', ?, 'hash', ?, 'COMUM', now())", admin, admin + "@exemplo.com",
					String.format("%011d", Math.floorMod(admin.getLeastSignificantBits(), 100_000_000_000L)));
			dono.update("INSERT INTO organizacao (id, tipo, nome, criado_em) VALUES (?, 'ESCRITORIO', 'Tarefas', now())",
					id);
			dono.update("INSERT INTO membro_organizacao (id, organizacao_id, usuario_id, papel, entrou_em) "
					+ "VALUES (?, ?, ?, 'ADMINISTRADOR', now())", UUID.randomUUID(), id, admin);
		});
		dono.update("INSERT INTO saldo_organizacao (organizacao_id, saldo, atualizado_em) VALUES (?, ?, now())", id,
				saldo);
		return id;
	}

	private int saldo(UUID organizacao) {
		return dono.queryForObject("SELECT saldo FROM saldo_organizacao WHERE organizacao_id = ?", Integer.class,
				organizacao);
	}

}
