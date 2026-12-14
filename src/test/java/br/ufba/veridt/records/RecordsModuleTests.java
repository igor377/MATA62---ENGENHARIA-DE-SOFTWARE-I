package br.ufba.veridt.records;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import br.ufba.veridt.TestcontainersConfiguration;
import br.ufba.veridt.anchoring.AnchorSubject;
import br.ufba.veridt.anchoring.EvidenceAnchoring;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.shared.audit.AuditRepository;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Role;
import br.ufba.veridt.storage.FileStorage;
import br.ufba.veridt.storage.InMemoryFileStorage;
import br.ufba.veridt.storage.StorageKeys;
import br.ufba.veridt.storage.StoredFile;
import jakarta.validation.ConstraintViolationException;

@ApplicationModuleTest
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import({ TestcontainersConfiguration.class, RecordsModuleTests.TestBeans.class, AuditLog.class,
		AuditRepository.class })
class RecordsModuleTests {

	/** O storage é outro módulo: aqui entra a implementação em memória. */
	@TestConfiguration(proxyBeanMethods = false)
	static class TestBeans {

		@Bean
		FileStorage fileStorage() {
			return new InMemoryFileStorage();
		}

	}

	private static final String SITE = "https://exemplo.com/pagina";

	/** A ancoragem é outro módulo: aqui só se confere o pedido. */
	@MockitoBean
	EvidenceAnchoring anchoring;

	private final RecordWriter writer;
	private final FileStorage storage;
	private final JdbcTemplate jdbc;

	private UUID organizacao;
	private UUID ana;

	RecordsModuleTests(RecordWriter writer, FileStorage storage,
			@Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate jdbc) {
		this.writer = writer;
		this.storage = storage;
		this.jdbc = jdbc;
	}

	@BeforeEach
	void preparar() {
		organizacao = UUID.randomUUID();
		ana = UUID.randomUUID();
		// Como numa requisição: as transações abertas pelo RecordWriter definem a organização no banco (RLS).
		OrganizationContext.set(new OrganizationContext(organizacao, Role.ADMINISTRADOR));
	}

	@AfterEach
	void limparOrganizacao() {
		OrganizationContext.clear();
	}

	@Test
	void iniciarAnexarEConcluirComPosicaoENomeDefinidosPeloServidor() {
		RecordRef registro = iniciar();
		RecordFileRef imagem = writer.attach(registro.id(), arquivo(RecordFileKind.IMAGEM, "image/png"));
		RecordFileRef video = writer.attach(registro.id(), arquivo(RecordFileKind.VIDEO, "video/webm"));
		writer.complete(registro.id());

		assertThat(registro.number()).isPositive();
		assertThat(imagem.position()).isEqualTo(1);
		assertThat(imagem.name()).isEqualTo("imagem-0001.png");
		assertThat(video.position()).isEqualTo(2);
		assertThat(video.name()).isEqualTo("video-0002.webm");
		Map<String, Object> linha = jdbc.queryForMap("SELECT status, finalizado_em FROM registro WHERE id = ?",
				registro.id());
		assertThat(linha.get("status")).isEqualTo("CONCLUIDO");
		assertThat(linha.get("finalizado_em")).isNotNull();
		verify(anchoring).request(eq(organizacao), eq(AnchorSubject.record(registro.id())), any());
	}

	@Test
	void registroSemArquivosNaoPedeAncoragem() {
		RecordRef registro = iniciar();
		writer.interrupt(registro.id());

		verify(anchoring, never()).request(any(), eq(AnchorSubject.record(registro.id())), any());
	}

	@Test
	void registroEncerradoNaoRecebeArquivosNemPeloBanco() {
		RecordRef registro = iniciar();
		writer.interrupt(registro.id());

		assertThatThrownBy(() -> writer.attach(registro.id(), arquivo(RecordFileKind.IMAGEM, "image/png")))
			.isInstanceOf(RecordClosedException.class);
		assertThatThrownBy(() -> jdbc.update("""
				INSERT INTO arquivo_registro (id, registro_id, ordem, tipo, nome, chave_armazenamento, tipo_conteudo,
					tamanho_bytes, sha256, url_pagina, capturado_em)
				VALUES (?, ?, 1, 'IMAGEM', 'imagem-0001.png', ?, 'image/png', 1, repeat('a', 64), ?, now())
				""", UUID.randomUUID(), registro.id(), "registros/" + UUID.randomUUID() + "/x.png", SITE))
			.isInstanceOf(DataAccessException.class);
	}

	@Test
	void bancoRecusaAlterarArquivosEOEstadoFinalDoRegistro() {
		RecordRef registro = iniciar();
		writer.attach(registro.id(), arquivo(RecordFileKind.IMAGEM, "image/png"));
		writer.complete(registro.id());

		assertThatThrownBy(() -> jdbc.update("UPDATE arquivo_registro SET sha256 = repeat('b', 64) WHERE registro_id = ?",
				registro.id()))
			.isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> jdbc.update("DELETE FROM arquivo_registro WHERE registro_id = ?", registro.id()))
			.isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> jdbc.update("UPDATE registro SET status = 'INTERROMPIDO' WHERE id = ?", registro.id()))
			.isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> jdbc.update("UPDATE registro SET titulo = 'Outro' WHERE id = ?", registro.id()))
			.isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> jdbc.update("DELETE FROM registro WHERE id = ?", registro.id()))
			.isInstanceOf(DataAccessException.class);
	}

	@Test
	void arquivoQueNaoConfereComOStorageERecusado() {
		RecordRef registro = iniciar();
		StoredFile gravado = gravar();

		NewRecordFile hashErrado = new NewRecordFile(RecordFileKind.IMAGEM,
				new StoredFile(gravado.key(), gravado.size(), "0".repeat(64)), "image/png", SITE, Instant.now());
		NewRecordFile inexistente = new NewRecordFile(RecordFileKind.IMAGEM,
				new StoredFile(StorageKeys.organizationPrefix(organizacao) + "nao-existe.png", 1, "0".repeat(64)), "image/png", SITE, Instant.now());

		assertThatThrownBy(() -> writer.attach(registro.id(), hashErrado)).isInstanceOf(RecordFileMismatchException.class);
		assertThatThrownBy(() -> writer.attach(registro.id(), inexistente))
			.isInstanceOf(RecordFileMismatchException.class);
	}

	@Test
	void registroIndicaOPrefixoDaOrganizacaoERecusaChaveDeFora() {
		RecordRef registro = iniciar();
		assertThat(registro.storagePrefix())
			.isEqualTo("organizacoes/" + organizacao + "/registros/" + registro.id() + "/");

		StoredFile deOutra = gravar(StorageKeys.organizationPrefix(UUID.randomUUID()) + "registros/x/parte.bin");
		StoredFile semPrefixo = gravar("registros/" + UUID.randomUUID() + "/parte.bin");

		assertThatThrownBy(() -> writer.attach(registro.id(),
				new NewRecordFile(RecordFileKind.IMAGEM, deOutra, "image/png", SITE, Instant.now())))
			.isInstanceOf(RecordFileOutsideOrganizationException.class);
		assertThatThrownBy(() -> writer.attach(registro.id(),
				new NewRecordFile(RecordFileKind.IMAGEM, semPrefixo, "image/png", SITE, Instant.now())))
			.isInstanceOf(RecordFileOutsideOrganizationException.class);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM arquivo_registro WHERE registro_id = ?", Integer.class,
				registro.id()))
			.isZero();
	}

	@Test
	void registroAntigoSemOrganizacaoFicaInvisivelAteAMigracao() {
		UUID antigo = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO registro (id, usuario_id, titulo, url, responsavel_nome, status, iniciado_em)
				VALUES (?, ?, 'Anterior à V12', ?, 'Ana Souza', 'EM_ANDAMENTO', now())
				""", antigo, ana, SITE);
		StoredFile chaveAntiga = gravar("registros/" + antigo + "/parte-0001.png");

		// O RLS não mostra linhas sem organização: migrar_recursos_para_organizacoes() as leva para a pessoal (V12).
		assertThatThrownBy(() -> writer.attach(antigo,
				new NewRecordFile(RecordFileKind.IMAGEM, chaveAntiga, "image/png", SITE, Instant.now())))
			.isInstanceOf(RecordNotFoundException.class);
	}

	@Test
	void organizacaoDoRegistroNaoMudaPeloBanco() {
		RecordRef registro = iniciar();

		assertThatThrownBy(() -> jdbc.update(
				"UPDATE registro SET organizacao_id = ?, status = 'CONCLUIDO', finalizado_em = now() WHERE id = ?",
				UUID.randomUUID(), registro.id()))
			.isInstanceOf(DataAccessException.class);
		assertThat(jdbc.queryForObject("SELECT organizacao_id FROM registro WHERE id = ?", UUID.class, registro.id()))
			.isEqualTo(organizacao);
	}

	@Test
	void mesmoArquivoNaoEAnexadoDuasVezes() {
		RecordRef registro = iniciar();
		NewRecordFile arquivo = arquivo(RecordFileKind.IMAGEM, "image/png");
		writer.attach(registro.id(), arquivo);

		assertThatThrownBy(() -> writer.attach(registro.id(), arquivo))
			.isInstanceOf(RecordFileAlreadyAttachedException.class);
	}

	@Test
	void concluirDuasVezesNaoTemEfeitoEInterromperUmConcluidoERecusado() {
		RecordRef registro = iniciar();
		writer.complete(registro.id());
		Object fim = jdbc.queryForObject("SELECT finalizado_em FROM registro WHERE id = ?", Object.class, registro.id());

		writer.complete(registro.id());

		assertThat(jdbc.queryForObject("SELECT finalizado_em FROM registro WHERE id = ?", Object.class, registro.id()))
			.isEqualTo(fim);
		assertThatThrownBy(() -> writer.interrupt(registro.id())).isInstanceOf(RecordClosedException.class);
	}

	@Test
	void registroInexistenteENaoEncontrado() {
		assertThatThrownBy(() -> writer.complete(UUID.randomUUID())).isInstanceOf(RecordNotFoundException.class);
	}

	@Test
	void urlQueNaoEHttpERecusada() {
		assertThatThrownBy(() -> writer.start(organizacao, ana, new NewRecord("Título", "ftp://exemplo.com", "Ana Souza")))
			.isInstanceOf(ConstraintViolationException.class);
		assertThatThrownBy(() -> writer.start(organizacao, ana, new NewRecord("Título", "javascript:alert(1)", "Ana Souza")))
			.isInstanceOf(ConstraintViolationException.class);
	}

	@Test
	void anexosConcorrentesRecebemPosicoesDistintas() throws Exception {
		RecordRef registro = iniciar();
		int threads = 10;
		List<NewRecordFile> arquivos = new ArrayList<>();
		for (int i = 0; i < threads; i++) {
			arquivos.add(arquivo(RecordFileKind.VIDEO, "video/webm"));
		}
		CountDownLatch largada = new CountDownLatch(1);
		List<Future<RecordFileRef>> tarefas = new ArrayList<>();
		try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
			for (NewRecordFile arquivo : arquivos) {
				tarefas.add(executor.submit(() -> {
					largada.await();
					return OrganizationContext.callAs(new OrganizationContext(organizacao, Role.ADMINISTRADOR),
							() -> writer.attach(registro.id(), arquivo));
				}));
			}
			largada.countDown();
			List<Integer> posicoes = new ArrayList<>();
			for (Future<RecordFileRef> tarefa : tarefas) {
				posicoes.add(tarefa.get().position());
			}
			assertThat(posicoes).containsExactlyInAnyOrder(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
		}
	}

	@Test
	void operacoesVaoParaAAuditoriaComOIdDoRegistro() {
		RecordRef registro = iniciar();
		writer.attach(registro.id(), arquivo(RecordFileKind.IMAGEM, "image/png"));
		writer.complete(registro.id());
		assertThatThrownBy(() -> writer.interrupt(registro.id())).isInstanceOf(RecordClosedException.class);

		List<Map<String, Object>> linhas = jdbc.queryForList(
				"SELECT operacao, resultado, usuario_id, detalhe FROM auditoria WHERE recurso_id = ? ORDER BY seq",
				registro.id());
		assertThat(linhas).extracting(linha -> linha.get("operacao") + ":" + linha.get("resultado"))
			.containsExactly("REGISTRO_INICIADO:SUCESSO", "ARQUIVO_ANEXADO:SUCESSO", "REGISTRO_CONCLUIDO:SUCESSO",
					"REGISTRO_INTERROMPIDO:FALHA");
		assertThat(linhas).allSatisfy(linha -> assertThat(linha.get("usuario_id")).isEqualTo(ana));
		assertThat(linhas.get(3).get("detalhe")).isEqualTo("REGISTRO_ENCERRADO");
	}

	private RecordRef iniciar() {
		return writer.start(organizacao, ana, new NewRecord("Página de teste", SITE, "Ana Souza"));
	}

	private NewRecordFile arquivo(RecordFileKind tipo, String tipoConteudo) {
		return new NewRecordFile(tipo, gravar(), tipoConteudo, SITE, Instant.now());
	}

	private StoredFile gravar() {
		return gravar(StorageKeys.organizationPrefix(organizacao) + "registros/" + UUID.randomUUID() + "/parte.bin");
	}

	private StoredFile gravar(String chave) {
		return storage.store(chave, new ByteArrayInputStream(("conteúdo " + chave).getBytes(StandardCharsets.UTF_8)));
	}

}
