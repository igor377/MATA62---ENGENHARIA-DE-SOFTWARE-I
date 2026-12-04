package br.ufba.veridt.shared.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;
import org.springframework.transaction.PlatformTransactionManager;

import br.ufba.veridt.TestcontainersConfiguration;

/** Modo compartilhado (TEN-10, IMP-01): o modo fica gravado no banco e instituição pública não existe. */
@SpringBootTest
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import(TestcontainersConfiguration.class)
class InstallationModeTests {

	private static final TenancyProperties COMPARTILHADO = new TenancyProperties(TenancyMode.SHARED,
			new TenancyProperties.Installation(null, null, null, null, null, null));

	private final JdbcTemplate app;
	private final JdbcTemplate dono;
	private final PlatformTransactionManager transactionManager;

	InstallationModeTests(JdbcTemplate app, @Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate dono,
			PlatformTransactionManager transactionManager) {
		this.app = app;
		this.dono = dono;
		this.transactionManager = transactionManager;
	}

	@Test
	void subidaGravaOModoCompartilhado() {
		assertThat(dono.queryForMap("SELECT modo, organizacao_instalacao FROM instalacao"))
			.containsEntry("modo", "COMPARTILHADO")
			.containsEntry("organizacao_instalacao", null);
		assertThat(dono.queryForObject("SELECT COUNT(*) FROM instalacao", Integer.class)).isOne();
	}

	@Test
	void instituicaoPublicaERecusadaForaDaInstalacaoDedicada() {
		assertThatThrownBy(() -> dono.update(
				"INSERT INTO organizacao (id, tipo, nome, criado_em) VALUES (?, 'INSTITUICAO_PUBLICA', 'Defensoria', now())",
				UUID.randomUUID()))
			.hasStackTraceContaining("Instituição pública só existe numa instalação dedicada");
	}

	@Test
	void bancoGravadoComOutroModoImpedeASubida() {
		UUID organizacao = UUID.randomUUID();
		dono.update("UPDATE instalacao SET modo = 'DEDICADO', organizacao_instalacao = ?", organizacao);
		try {
			assertThatThrownBy(() -> new InstallationModeGuard(COMPARTILHADO, app, transactionManager).verify())
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("DEDICADO")
				.hasMessageContaining("TEN-11");
		}
		finally {
			dono.update("UPDATE instalacao SET modo = 'COMPARTILHADO', organizacao_instalacao = NULL");
		}
		new InstallationModeGuard(COMPARTILHADO, app, transactionManager).verify();
	}

	@Test
	void aplicacaoNaoAlteraOModoGravado() {
		assertThatThrownBy(() -> app.update("UPDATE instalacao SET modo = 'DEDICADO'"))
			.hasStackTraceContaining("permission denied");
		assertThatThrownBy(() -> app.update("DELETE FROM instalacao"))
			.hasStackTraceContaining("permission denied");
	}

}
