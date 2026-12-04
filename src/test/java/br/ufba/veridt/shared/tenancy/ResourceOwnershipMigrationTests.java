package br.ufba.veridt.shared.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;
import org.springframework.transaction.support.TransactionTemplate;

import br.ufba.veridt.TestcontainersConfiguration;

/**
 * V12 (TEN-02 a TEN-04): o que existia antes, sem organização, passa para a organização pessoal do usuário. A função
 * {@code migrar_recursos_para_organizacoes()} roda na migration e é testada aqui com linhas antigas inseridas por SQL.
 */
@SpringBootTest
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import(TestcontainersConfiguration.class)
class ResourceOwnershipMigrationTests {

	private static final String SITE = "https://exemplo.com/";

	private final JdbcTemplate jdbc;
	private final TransactionTemplate transaction;

	/** Como na migration, a função roda com o dono: só ele altera as linhas de todas as organizações e os triggers. */
	ResourceOwnershipMigrationTests(@Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate jdbc) {
		this.jdbc = jdbc;
		this.transaction = TestcontainersConfiguration.transacaoDoDono(jdbc);
	}

	@Test
	void recursosAntigosVaoParaAOrganizacaoPessoalComOMesmoSaldo() {
		UUID ana = usuarioComOrganizacaoPessoal();
		UUID pessoal = jdbc.queryForObject("SELECT id FROM organizacao WHERE usuario_pessoal_id = ?", UUID.class, ana);
		UUID semOrganizacao = UUID.randomUUID();
		UUID movimentacao = movimentacaoAntiga(ana, 37);
		UUID movimentacaoOrfa = movimentacaoAntiga(semOrganizacao, 5);
		UUID pedido = pedidoAntigo(ana);
		UUID registro = registroAntigo(ana);
		jdbc.update("INSERT INTO saldo_credito (usuario_id, saldo, atualizado_em) VALUES (?, 37, now())", ana);

		Integer alteradas = migrar();
		Integer deNovo = migrar();

		assertThat(alteradas).isGreaterThanOrEqualTo(4);
		assertThat(deNovo).isZero();
		assertThat(organizacaoDe("movimentacao_credito", movimentacao)).isEqualTo(pessoal);
		assertThat(organizacaoDe("pedido_credito", pedido)).isEqualTo(pessoal);
		assertThat(organizacaoDe("registro", registro)).isEqualTo(pessoal);
		assertThat(organizacaoDe("movimentacao_credito", movimentacaoOrfa)).isNull();
		assertThat(jdbc.queryForObject("SELECT saldo FROM saldo_organizacao WHERE organizacao_id = ?", Integer.class,
				pessoal))
			.isEqualTo(jdbc.queryForObject("SELECT saldo FROM saldo_credito WHERE usuario_id = ?", Integer.class, ana));
	}

	@Test
	void saldoQueAOrganizacaoJaTemNaoESobrescrito() {
		UUID ana = usuarioComOrganizacaoPessoal();
		UUID pessoal = jdbc.queryForObject("SELECT id FROM organizacao WHERE usuario_pessoal_id = ?", UUID.class, ana);
		jdbc.update("INSERT INTO saldo_credito (usuario_id, saldo, atualizado_em) VALUES (?, 37, now())", ana);
		jdbc.update("INSERT INTO saldo_organizacao (organizacao_id, saldo, atualizado_em) VALUES (?, 3, now())",
				pessoal);

		migrar();

		assertThat(jdbc.queryForObject("SELECT saldo FROM saldo_organizacao WHERE organizacao_id = ?", Integer.class,
				pessoal))
			.isEqualTo(3);
	}

	@Test
	void extratoERegistroContinuamSemAceitarUpdateDepoisDaMigracao() {
		UUID ana = usuarioComOrganizacaoPessoal();
		UUID movimentacao = movimentacaoAntiga(ana, 1);

		migrar();

		assertThatThrownBy(() -> jdbc.update("UPDATE movimentacao_credito SET quantidade = 2 WHERE id = ?", movimentacao))
			.isInstanceOf(DataAccessException.class);
	}

	private Integer migrar() {
		return transaction
			.execute(status -> jdbc.queryForObject("SELECT migrar_recursos_para_organizacoes()", Integer.class));
	}

	private UUID organizacaoDe(String tabela, UUID id) {
		return jdbc.queryForObject("SELECT organizacao_id FROM " + tabela + " WHERE id = ?", UUID.class, id);
	}

	private UUID usuarioComOrganizacaoPessoal() {
		UUID id = UUID.randomUUID();
		String cpf = String.format("%011d", ThreadLocalRandom.current().nextLong(100_000_000_000L));
		jdbc.update("INSERT INTO usuario (id, nome_completo, email, senha_hash, cpf, tipo, criado_em) "
				+ "VALUES (?, 'Teste', ?, 'hash', ?, 'COMUM', now())", id, id + "@exemplo.com", cpf);
		transaction.execute(status -> jdbc.queryForObject("SELECT criar_organizacoes_pessoais_pendentes()", Integer.class));
		return id;
	}

	/** Como a versão anterior grava: sem organizacao_id. */
	private UUID movimentacaoAntiga(UUID usuario, int quantidade) {
		UUID id = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO movimentacao_credito
					(id, usuario_id, tipo, quantidade, saldo_apos, origem, chave_idempotencia, criado_em)
				VALUES (?, ?, 'CREDITO', ?, ?, 'COMPRA', ?, now())
				""", id, usuario, quantidade, quantidade, "antiga:" + id);
		return id;
	}

	private UUID pedidoAntigo(UUID usuario) {
		UUID id = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO pedido_credito (id, usuario_id, chave_idempotencia, pacote_id, pacote_codigo, pacote_nome,
					creditos, valor_por_credito, valor_total, metodo, status, fat_nome, fat_email, fat_telefone, fat_cpf,
					fat_cep, fat_logradouro, fat_numero, fat_bairro, fat_cidade, fat_uf, criado_em)
				SELECT ?, ?, ?, id, codigo, nome, 10, 5.00, 50.00, 'PIX', 'PENDENTE', 'Ana Souza', 'ana@exemplo.com',
					'71999998888', '52998224725', '40170110', 'Rua A', '1', 'Centro', 'Salvador', 'BA', now()
				FROM pacote_credito WHERE codigo = 'BASICO'
				""", id, usuario, "antiga-" + id);
		return id;
	}

	private UUID registroAntigo(UUID usuario) {
		UUID id = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO registro (id, usuario_id, titulo, url, responsavel_nome, status, iniciado_em)
				VALUES (?, ?, 'Anterior à V12', ?, 'Ana Souza', 'EM_ANDAMENTO', now())
				""", id, usuario, SITE);
		return id;
	}

}
