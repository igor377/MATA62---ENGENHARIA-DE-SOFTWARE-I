package br.ufba.veridt.shared.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;

import br.ufba.veridt.TestcontainersConfiguration;
import br.ufba.veridt.shared.audit.AuditOriginService.OriginCheck;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Role;

/**
 * Origem do acesso fora da cadeia (AUD-03, P10): IP e user-agent em {@code auditoria_origem}, só o compromisso na
 * cadeia, e a retenção apaga a origem sem quebrar a verificação.
 */
@SpringBootTest
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import(TestcontainersConfiguration.class)
class AuditOriginTests {

	enum TestOperation implements AuditOperation {
		TESTE_ORIGEM
	}

	private final AuditLog auditLog;
	private final AuditOriginService origins;
	private final AuditOriginRetentionTask retention;
	private final AuditChainVerifier verifier;
	/** Dono: lê sem RLS e simula a passagem do tempo e a adulteração da origem. */
	private final JdbcTemplate dono;

	AuditOriginTests(AuditLog auditLog, AuditOriginService origins, AuditOriginRetentionTask retention,
			AuditChainVerifier verifier, @Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate dono) {
		this.auditLog = auditLog;
		this.origins = origins;
		this.retention = retention;
		this.verifier = verifier;
		this.dono = dono;
	}

	@AfterEach
	void limparContexto() {
		AuditContext.set(null);
		OrganizationContext.clear();
	}

	@Test
	void origemConfereComOCompromissoEDetectaAlteracao() {
		UUID usuario = UUID.randomUUID();
		UUID organizacao = UUID.randomUUID();
		AuditContext.set(AuditContext.http(UUID.randomUUID(), "198.51.100.7", "Navegador/2.0"));
		auditLog.recordSuccess(TestOperation.TESTE_ORIGEM, usuario);
		naOrganizacao(organizacao, () -> auditLog.recordSuccess(TestOperation.TESTE_ORIGEM, usuario));
		UUID daInstalacao = evento(null, usuario);
		UUID daOrganizacao = evento(organizacao, usuario);

		assertThat(origins.check(AuditStream.installation(), daInstalacao)).isEqualTo(OriginCheck.CONFERE);
		assertThat(origins.check(AuditStream.organization(organizacao), daOrganizacao)).isEqualTo(OriginCheck.CONFERE);
		// O RLS esconde a origem de outro fluxo.
		assertThat(origins.check(AuditStream.installation(), daOrganizacao)).isEqualTo(OriginCheck.AUSENTE);
		assertThat(dono.queryForObject("SELECT ip_origem IS NULL AND agente_usuario IS NULL FROM auditoria WHERE id = ?",
				Boolean.class, daInstalacao))
			.isTrue();

		dono.update("UPDATE auditoria_origem SET ip_origem = '203.0.113.1' WHERE auditoria_id = ?", daInstalacao);
		try {
			assertThat(origins.check(AuditStream.installation(), daInstalacao)).isEqualTo(OriginCheck.DIVERGE);
		}
		finally {
			dono.update("UPDATE auditoria_origem SET ip_origem = '198.51.100.7' WHERE auditoria_id = ?", daInstalacao);
		}
	}

	@Test
	void retencaoApagaSoAsOrigensVencidasEACadeiaContinuaValida() {
		UUID usuario = UUID.randomUUID();
		UUID organizacao = UUID.randomUUID();
		AuditContext.set(AuditContext.http(UUID.randomUUID(), "198.51.100.8", "Navegador/3.0"));
		auditLog.recordSuccess(TestOperation.TESTE_ORIGEM, usuario);
		naOrganizacao(organizacao, () -> auditLog.recordSuccess(TestOperation.TESTE_ORIGEM, usuario));
		naOrganizacao(organizacao, () -> auditLog.recordFailure(TestOperation.TESTE_ORIGEM, usuario, "RECENTE"));
		UUID antigaDaInstalacao = evento(null, usuario);
		UUID antigaDaOrganizacao = dono.queryForObject(
				"SELECT id FROM auditoria WHERE organizacao_id = ? AND usuario_id = ? AND resultado = 'SUCESSO'",
				UUID.class, organizacao, usuario);
		UUID recente = dono.queryForObject(
				"SELECT id FROM auditoria WHERE organizacao_id = ? AND usuario_id = ? AND resultado = 'FALHA'",
				UUID.class, organizacao, usuario);
		Instant limite = Instant.now().minus(Duration.ofDays(180));
		dono.update("UPDATE auditoria_origem SET ocorrido_em = now() - interval '400 days' WHERE auditoria_id IN (?, ?)",
				antigaDaInstalacao, antigaDaOrganizacao);

		int apagadas = retention.purgeBefore(limite);

		assertThat(apagadas).isGreaterThanOrEqualTo(2);
		assertThat(origins.check(AuditStream.installation(), antigaDaInstalacao)).isEqualTo(OriginCheck.AUSENTE);
		assertThat(origins.check(AuditStream.organization(organizacao), antigaDaOrganizacao))
			.isEqualTo(OriginCheck.AUSENTE);
		assertThat(origins.check(AuditStream.organization(organizacao), recente)).isEqualTo(OriginCheck.CONFERE);
		assertThat(verifier.verify()).isEmpty();
		assertThat(verifier.verify(AuditStream.organization(organizacao))).isEmpty();
		assertThat(dono.queryForObject("""
				SELECT COUNT(*) FROM auditoria
				WHERE organizacao_id IS NULL AND operacao = 'LIMPEZA_ORIGEM_AUDITORIA' AND detalhe = ?
				""", Integer.class, "APAGADAS:" + apagadas))
			.isOne();
	}

	private UUID evento(UUID organizacao, UUID usuario) {
		return dono.queryForObject(
				"SELECT id FROM auditoria WHERE organizacao_id IS NOT DISTINCT FROM CAST(? AS UUID) AND usuario_id = ?",
				UUID.class, organizacao, usuario);
	}

	private static void naOrganizacao(UUID organizacao, Runnable tarefa) {
		OrganizationContext.runAs(new OrganizationContext(organizacao, Role.ADMINISTRADOR), tarefa);
	}

}
