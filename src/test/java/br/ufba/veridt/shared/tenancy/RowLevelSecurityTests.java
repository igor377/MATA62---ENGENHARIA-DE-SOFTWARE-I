package br.ufba.veridt.shared.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import br.ufba.veridt.TestcontainersConfiguration;

/**
 * A segunda barreira entre organizações (ADR-0004, TEN-06 e TEN-07): o usuário da aplicação não ignora o Row-Level
 * Security e só enxerga e grava linhas da organização definida na transação.
 */
@SpringBootTest
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import(TestcontainersConfiguration.class)
class RowLevelSecurityTests {

	private static final String SITE = "https://exemplo.com/";

	private final JdbcTemplate app;
	private final JdbcTemplate dono;
	private final TransactionTemplate transaction;
	private final TenantDatabase tenantDatabase;

	private UUID orgA;
	private UUID orgB;

	RowLevelSecurityTests(JdbcTemplate app, @Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate dono,
			PlatformTransactionManager transactionManager, TenantDatabase tenantDatabase) {
		this.app = app;
		this.dono = dono;
		this.transaction = new TransactionTemplate(transactionManager);
		this.tenantDatabase = tenantDatabase;
	}

	@BeforeEach
	void preparar() {
		orgA = UUID.randomUUID();
		orgB = UUID.randomUUID();
		for (UUID org : List.of(orgA, orgB)) {
			dono.update("INSERT INTO saldo_organizacao (organizacao_id, saldo, atualizado_em) VALUES (?, 5, now())", org);
			UUID registro = registro(org);
			dono.update("""
					INSERT INTO arquivo_registro (id, registro_id, ordem, tipo, nome, chave_armazenamento, tipo_conteudo,
						tamanho_bytes, sha256, url_pagina, capturado_em)
					VALUES (?, ?, 1, 'IMAGEM', 'imagem-0001.png', ?, 'image/png', 1, ?, ?, now())
					""", UUID.randomUUID(), registro, "organizacoes/" + org + "/registros/" + registro + "/a.png",
					"0".repeat(64), SITE);
		}
	}

	/**
	 * Toda tabela com dados de organização precisa de RLS ativo e forçado: uma tabela nova sem ele falha aqui. A única
	 * exceção é auditoria_cadeia (V17): guarda só a posição e o hash da cabeça de cada fluxo, sem dado de cliente, e o
	 * verificador precisa listar todos os fluxos. O mesmo vale para pagamento_roteamento (V20): só o par pedido e
	 * organização, lido pelo webhook de pagamento, que chega sem organização (P16).
	 */
	@Test
	void todaTabelaComOrganizacaoTemRlsAtivoEForcado() {
		List<Map<String, Object>> tabelas = dono.queryForList("""
				SELECT c.relname AS tabela, c.relrowsecurity AS ativo, c.relforcerowsecurity AS forcado
				FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
				WHERE n.nspname = 'public' AND c.relkind = 'r' AND (c.relname = 'arquivo_registro' OR EXISTS (
					SELECT 1 FROM information_schema.columns col
					WHERE col.table_schema = 'public' AND col.table_name = c.relname AND col.column_name = 'organizacao_id'))
					AND c.relname NOT IN ('auditoria_cadeia', 'pagamento_roteamento')
				""");

		assertThat(tabelas).extracting(linha -> linha.get("tabela"))
			.contains("saldo_organizacao", "movimentacao_credito", "pedido_credito", "registro", "arquivo_registro",
					"membro_organizacao", "convite_organizacao", "auditoria", "auditoria_origem", "sessao_captura", "ancoragem",
					"relatorio_registro", "concessao_credito");
		assertThat(tabelas).allSatisfy(linha -> assertThat(linha)
			.as("RLS de %s", linha.get("tabela"))
			.containsEntry("ativo", true)
			.containsEntry("forcado", true));
	}

	@Test
	void aplicacaoSoEnxergaAOrganizacaoDaTransacao() {
		List<UUID> saldos = naOrganizacao(orgA,
				() -> app.queryForList("SELECT organizacao_id FROM saldo_organizacao", UUID.class));
		List<UUID> registros = naOrganizacao(orgA,
				() -> app.queryForList("SELECT organizacao_id FROM registro", UUID.class));
		List<String> arquivos = naOrganizacao(orgA,
				() -> app.queryForList("SELECT chave_armazenamento FROM arquivo_registro", String.class));

		assertThat(saldos).containsExactly(orgA);
		assertThat(registros).isNotEmpty().containsOnly(orgA);
		assertThat(arquivos).isNotEmpty().allSatisfy(chave -> assertThat(chave).startsWith("organizacoes/" + orgA));
	}

	@Test
	void semOrganizacaoNadaAparece() {
		Integer comTransacao = transaction
			.execute(status -> app.queryForObject("SELECT COUNT(*) FROM saldo_organizacao", Integer.class));
		Integer semTransacao = app.queryForObject("SELECT COUNT(*) FROM registro", Integer.class);

		assertThat(comTransacao).isZero();
		assertThat(semTransacao).isZero();
	}

	@Test
	void gravarOuAlterarEmOutraOrganizacaoERecusado() {
		assertThatThrownBy(() -> naOrganizacao(orgA, () -> app.update(
				"INSERT INTO saldo_organizacao (organizacao_id, saldo, atualizado_em) VALUES (?, 1, now())",
				UUID.randomUUID())))
			.isInstanceOf(DataAccessException.class)
			.hasStackTraceContaining("row-level security");
		assertThatThrownBy(() -> naOrganizacao(orgA, () -> registroPeloApp(orgB)))
			.hasStackTraceContaining("row-level security");

		// UPDATE sem filtro só alcança a organização da transação.
		Integer alteradas = naOrganizacao(orgA, () -> app.update("UPDATE saldo_organizacao SET saldo = saldo + 1"));
		assertThat(alteradas).isOne();
		assertThat(dono.queryForObject("SELECT saldo FROM saldo_organizacao WHERE organizacao_id = ?", Integer.class,
				orgB))
			.isEqualTo(5);
	}

	@Test
	void tenantDatabaseExigeTransacaoEValeSoNela() {
		assertThatThrownBy(() -> tenantDatabase.useOrganization(orgA)).isInstanceOf(IllegalStateException.class);

		Integer dentro = transaction.execute(status -> {
			tenantDatabase.useOrganization(orgB);
			return app.queryForObject("SELECT COUNT(*) FROM saldo_organizacao WHERE organizacao_id = ?", Integer.class,
					orgB);
		});
		Integer depois = transaction.execute(
				status -> app.queryForObject("SELECT COUNT(*) FROM saldo_organizacao", Integer.class));

		assertThat(dentro).isOne();
		assertThat(depois).isZero();
	}

	@Test
	void usuarioDaAplicacaoNaoTemPrivilegiosParaContornarABarreira() {
		Map<String, Object> papel = app.queryForMap(
				"SELECT current_user AS usuario, rolsuper, rolbypassrls FROM pg_roles WHERE rolname = current_user");
		assertThat(papel).containsEntry("usuario", TestcontainersConfiguration.APP_USER)
			.containsEntry("rolsuper", false)
			.containsEntry("rolbypassrls", false);
		assertThat(dono.queryForObject(
				"SELECT COUNT(*) FROM pg_tables WHERE schemaname = 'public' AND tableowner = ?", Integer.class,
				TestcontainersConfiguration.APP_USER))
			.isZero();

		assertThatThrownBy(() -> app.execute("ALTER TABLE registro DISABLE ROW LEVEL SECURITY"))
			.hasStackTraceContaining("must be owner");
		assertThatThrownBy(() -> app.execute("ALTER TABLE auditoria DISABLE TRIGGER auditoria_somente_insercao_trg"))
			.hasStackTraceContaining("must be owner");
		assertThatThrownBy(() -> app.update("UPDATE auditoria SET detalhe = 'x' WHERE false"))
			.hasStackTraceContaining("permission denied");
		assertThatThrownBy(() -> app.update("DELETE FROM movimentacao_credito WHERE false"))
			.hasStackTraceContaining("permission denied");
		assertThatThrownBy(() -> app.queryForObject("SELECT COUNT(*) FROM flyway_schema_history", Integer.class))
			.hasStackTraceContaining("permission denied");
	}

	private <T> T naOrganizacao(UUID organizacao, java.util.function.Supplier<T> tarefa) {
		return OrganizationContext.callAs(new OrganizationContext(organizacao, Role.ADMINISTRADOR),
				() -> transaction.execute(status -> tarefa.get()));
	}

	private UUID registro(UUID organizacao) {
		UUID id = UUID.randomUUID();
		dono.update("""
				INSERT INTO registro (id, organizacao_id, usuario_id, titulo, url, responsavel_nome, status, iniciado_em)
				VALUES (?, ?, ?, 'RLS', ?, 'Ana Souza', 'EM_ANDAMENTO', now())
				""", id, organizacao, UUID.randomUUID(), SITE);
		return id;
	}

	private int registroPeloApp(UUID organizacao) {
		return app.update("""
				INSERT INTO registro (id, organizacao_id, usuario_id, titulo, url, responsavel_nome, status, iniciado_em)
				VALUES (?, ?, ?, 'RLS', ?, 'Ana Souza', 'EM_ANDAMENTO', now())
				""", UUID.randomUUID(), organizacao, UUID.randomUUID(), SITE);
	}

}
