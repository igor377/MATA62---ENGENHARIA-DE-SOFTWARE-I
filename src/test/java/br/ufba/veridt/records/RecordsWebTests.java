package br.ufba.veridt.records;

import static org.assertj.core.api.Assertions.assertThat;
import static br.ufba.veridt.shared.tenancy.TenancyTestData.logado;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.web.servlet.MockMvc;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import br.ufba.veridt.TestcontainersConfiguration;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Role;
import br.ufba.veridt.shared.tenancy.TenancyTestData;
import br.ufba.veridt.storage.FileStorage;
import br.ufba.veridt.storage.InMemoryFileStorage;
import br.ufba.veridt.storage.StoredFile;

/** Rotas de registros pela cadeia real de filtros, com um storage em memória que o teste consegue adulterar. */
@SpringBootTest
@AutoConfigureMockMvc
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import({ TestcontainersConfiguration.class, RecordsWebTests.TestBeans.class,
		TenancyTestData.TodosAdministradores.class })
class RecordsWebTests {

	private static final String SITE = "https://exemplo.com/";

	/** Storage em memória em que o teste troca o conteúdo de um arquivo, como faria quem mexesse no bucket. */
	static class TamperableFileStorage implements FileStorage {

		private final InMemoryFileStorage delegate = new InMemoryFileStorage();

		private final Set<String> tampered = ConcurrentHashMap.newKeySet();

		void adulterar(String key) {
			tampered.add(key);
		}

		@Override
		public StoredFile store(String key, InputStream content) {
			return delegate.store(key, content);
		}

		@Override
		public InputStream open(String key) {
			if (tampered.contains(key)) {
				delegate.open(key);
				return new ByteArrayInputStream("conteúdo adulterado".getBytes(StandardCharsets.UTF_8));
			}
			return delegate.open(key);
		}

		@Override
		public Optional<StoredFile> find(String key) {
			return delegate.find(key);
		}

	}

	@TestConfiguration(proxyBeanMethods = false)
	static class TestBeans {

		@Bean
		@Primary
		TamperableFileStorage tamperableFileStorage() {
			return new TamperableFileStorage();
		}

	}

	private final MockMvc mvc;
	private final RecordWriter writer;
	private final TamperableFileStorage storage;
	private final JdbcTemplate jdbc;
	private final JsonMapper json;

	private UUID ana;
	private UUID bruno;

	private final TenancyTestData.OrganizacoesDeTeste organizacoes;

	RecordsWebTests(MockMvc mvc, RecordWriter writer, TamperableFileStorage storage, @Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate jdbc,
			JsonMapper json, TenancyTestData.OrganizacoesDeTeste organizacoes) {
		this.organizacoes = organizacoes;
		this.mvc = mvc;
		this.writer = writer;
		this.storage = storage;
		this.jdbc = jdbc;
		this.json = json;
	}

	@BeforeEach
	void preparar() {
		ana = UUID.randomUUID();
		bruno = UUID.randomUUID();
	}

	@Test
	void rotasExigemLogin() throws Exception {
		mvc.perform(get("/api/records")).andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("NAO_AUTENTICADO"));
		mvc.perform(get("/api/records/" + UUID.randomUUID() + "/export")).andExpect(status().isUnauthorized());
	}

	@Test
	void listagemMostraSoOsRegistrosDaOrganizacaoDoMaisNovoParaOMaisAntigo() throws Exception {
		RecordRef primeiro = iniciar(ana, "Primeiro", SITE);
		RecordRef segundo = iniciar(ana, "Segundo", SITE);
		RecordRef terceiro = iniciar(ana, "Terceiro", SITE);
		iniciar(bruno, "De outra organização", SITE);

		mvc.perform(get("/api/records").param("size", "2").with(logado(ana)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.totalElements").value(3))
			.andExpect(jsonPath("$.totalPages").value(2))
			.andExpect(jsonPath("$.content.length()").value(2))
			.andExpect(jsonPath("$.content[0].id").value(terceiro.id().toString()))
			.andExpect(jsonPath("$.content[0].number").value(terceiro.number()))
			.andExpect(jsonPath("$.content[0].status").value("EM_ANDAMENTO"))
			.andExpect(jsonPath("$.content[1].id").value(segundo.id().toString()));
		mvc.perform(get("/api/records").param("page", "1").param("size", "2").with(logado(ana)))
			.andExpect(jsonPath("$.content[0].id").value(primeiro.id().toString()));
	}

	@Test
	void filtrosPorStatusBuscaLiteralEPeriodo() throws Exception {
		RecordRef cem = iniciar(ana, "Desconto de 100% hoje", SITE);
		iniciar(ana, "Desconto de 1000 reais", SITE);
		RecordRef pelaUrl = iniciar(ana, "Outro", "https://loja.exemplo.com/oferta_especial");
		naOrganizacaoDe(cem, () -> writer.complete(cem.id()));

		mvc.perform(get("/api/records").param("status", "CONCLUIDO").with(logado(ana)))
			.andExpect(jsonPath("$.totalElements").value(1))
			.andExpect(jsonPath("$.content[0].id").value(cem.id().toString()));
		mvc.perform(get("/api/records").param("q", "100%").with(logado(ana)))
			.andExpect(jsonPath("$.totalElements").value(1))
			.andExpect(jsonPath("$.content[0].id").value(cem.id().toString()));
		mvc.perform(get("/api/records").param("q", "OFERTA_ESP").with(logado(ana)))
			.andExpect(jsonPath("$.totalElements").value(1))
			.andExpect(jsonPath("$.content[0].id").value(pelaUrl.id().toString()));
		mvc.perform(get("/api/records").param("from", Instant.now().plus(1, ChronoUnit.HOURS).toString())
			.with(logado(ana)))
			.andExpect(jsonPath("$.totalElements").value(0));
	}

	@Test
	void detalheTrazTiposContagensEArquivosEmOrdem() throws Exception {
		RecordRef registro = iniciar(ana, "Com arquivos", SITE);
		StoredFile imagem = anexar(registro, RecordFileKind.IMAGEM, "image/png");
		anexar(registro, RecordFileKind.VIDEO, "video/webm");
		anexar(registro, RecordFileKind.IMAGEM, "image/png");

		mvc.perform(get("/api/records/" + registro.id()).with(logado(ana)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.responsible").value("Ana Souza"))
			.andExpect(jsonPath("$.dataTypes[0]").value("IMAGEM"))
			.andExpect(jsonPath("$.dataTypes[1]").value("VIDEO"))
			.andExpect(jsonPath("$.imageCount").value(2))
			.andExpect(jsonPath("$.videoCount").value(1))
			.andExpect(jsonPath("$.files[0].name").value("imagem-0001.png"))
			.andExpect(jsonPath("$.files[0].sha256").value(imagem.sha256()))
			.andExpect(jsonPath("$.files[1].name").value("video-0002.webm"))
			.andExpect(jsonPath("$.files[0].storageKey").doesNotExist());
	}

	@Test
	void membrosDaMesmaOrganizacaoVeemEExportamOsRegistrosUmDoOutro() throws Exception {
		UUID escritorio = UUID.randomUUID();
		organizacoes.definir(ana, escritorio, Role.REGISTRADOR);
		organizacoes.definir(bruno, escritorio, Role.CONSULTA);
		RecordRef daAna = iniciar(ana, "Da Ana", SITE);
		anexar(daAna, RecordFileKind.IMAGEM, "image/png");
		naOrganizacaoDe(daAna, () -> writer.complete(daAna.id()));

		mvc.perform(get("/api/records").with(logado(bruno)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content[0].id").value(daAna.id().toString()));
		mvc.perform(get("/api/records/" + daAna.id()).with(logado(bruno))).andExpect(status().isOk());
		mvc.perform(get("/api/records/" + daAna.id() + "/export").with(logado(bruno))).andExpect(status().isOk());
		assertThat(jdbc.queryForObject("SELECT usuario_id FROM registro WHERE id = ?", UUID.class, daAna.id()))
			.isEqualTo(ana);
	}

	@Test
	void registroDeOutraOrganizacaoOuIdInvalidoRespondeNaoEncontrado() throws Exception {
		RecordRef doBruno = iniciar(bruno, "Do Bruno", SITE);
		naOrganizacaoDe(doBruno, () -> writer.complete(doBruno.id()));

		for (String caminho : new String[] { "/api/records/" + doBruno.id(), "/api/records/" + doBruno.id() + "/export",
				"/api/records/nao-e-uuid", "/api/records/" + UUID.randomUUID() }) {
			mvc.perform(get(caminho).with(logado(ana)))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("REGISTRO_NAO_ENCONTRADO"));
		}
	}

	@Test
	void exportacaoTrazArquivosManifestoESomasDeVerificacao() throws Exception {
		RecordRef registro = iniciar(ana, "Para exportar", SITE);
		StoredFile imagem = anexar(registro, RecordFileKind.IMAGEM, "image/png");
		StoredFile video = anexar(registro, RecordFileKind.VIDEO, "video/webm");
		naOrganizacaoDe(registro, () -> writer.complete(registro.id()));

		byte[] zip = mvc.perform(get("/api/records/" + registro.id() + "/export").with(logado(ana)))
			.andExpect(status().isOk())
			.andExpect(header().string("Content-Type", "application/zip"))
			.andExpect(header().string("Content-Disposition",
					"attachment; filename=\"registro-%06d.zip\"".formatted(registro.number())))
			.andReturn()
			.getResponse()
			.getContentAsByteArray();

		Map<String, byte[]> entradas = descompactar(zip);
		assertThat(entradas.keySet()).containsExactly("imagem-0001.png", "video-0002.webm", "manifesto.json",
				"SHA256SUMS");
		assertThat(sha256(entradas.get("imagem-0001.png"))).isEqualTo(imagem.sha256());
		assertThat(new String(entradas.get("SHA256SUMS"), StandardCharsets.UTF_8))
			.isEqualTo(imagem.sha256() + "  imagem-0001.png\n" + video.sha256() + "  video-0002.webm\n");
		JsonNode manifesto = json.readTree(entradas.get("manifesto.json"));
		assertThat(manifesto.get("id").asString()).isEqualTo(registro.id().toString());
		assertThat(manifesto.get("files").get(1).get("sha256").asString()).isEqualTo(video.sha256());
		assertThat(manifesto.has("responsibleName")).isFalse();
		assertThat(auditoria(registro, "EXPORTACAO_ZIP")).containsExactly("SUCESSO");
	}

	@Test
	void registroInterrompidoExportaAsPartesSalvas() throws Exception {
		RecordRef registro = iniciar(ana, "Interrompido", SITE);
		anexar(registro, RecordFileKind.VIDEO, "video/webm");
		naOrganizacaoDe(registro, () -> writer.interrupt(registro.id()));

		byte[] zip = mvc.perform(get("/api/records/" + registro.id() + "/export").with(logado(ana)))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsByteArray();

		assertThat(descompactar(zip)).containsKey("video-0001.webm");
	}

	@Test
	void registroEmAndamentoNaoEExportado() throws Exception {
		RecordRef registro = iniciar(ana, "Em andamento", SITE);

		mvc.perform(get("/api/records/" + registro.id() + "/export").with(logado(ana)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("REGISTRO_EM_ANDAMENTO"));
	}

	@Test
	void arquivoAdulteradoImpedeAExportacaoEVaiParaAAuditoria() throws Exception {
		RecordRef registro = iniciar(ana, "Adulterado", SITE);
		anexar(registro, RecordFileKind.IMAGEM, "image/png");
		StoredFile segundo = anexar(registro, RecordFileKind.IMAGEM, "image/png");
		naOrganizacaoDe(registro, () -> writer.complete(registro.id()));
		storage.adulterar(segundo.key());

		mvc.perform(get("/api/records/" + registro.id() + "/export").with(logado(ana)))
			.andExpect(status().isUnprocessableContent())
			.andExpect(header().doesNotExist("Content-Disposition"))
			.andExpect(jsonPath("$.code").value("INTEGRIDADE_VIOLADA"));

		assertThat(jdbc.queryForList("""
				SELECT resultado || ':' || detalhe FROM auditoria
				WHERE recurso_id = ? AND operacao = 'VERIFICACAO_INTEGRIDADE'
				""", String.class, registro.id())).containsExactly("FALHA:ARQUIVO_DIVERGENTE:2");
		assertThat(auditoria(registro, "EXPORTACAO_ZIP")).isEmpty();
	}

	/** Registro feito pelo membro na organização ativa dele. */
	private RecordRef iniciar(UUID membro, String titulo, String url) {
		UUID organizacao = organizacoes.defaultOrganization(membro).orElseThrow().organizationId();
		return OrganizationContext.callAs(new OrganizationContext(organizacao, Role.ADMINISTRADOR),
				() -> writer.start(organizacao, membro, new NewRecord(titulo, url, "Ana Souza")));
	}

	/** Fora de uma requisição, o RecordWriter só enxerga o registro com a organização dele definida (RLS). */
	private void naOrganizacaoDe(RecordRef registro, Runnable tarefa) {
		UUID organizacao = jdbc.queryForObject("SELECT organizacao_id FROM registro WHERE id = ?", UUID.class,
				registro.id());
		OrganizationContext.runAs(new OrganizationContext(organizacao, Role.ADMINISTRADOR), tarefa);
	}

	private StoredFile anexar(RecordRef registro, RecordFileKind tipo, String tipoConteudo) {
		String chave = registro.storagePrefix() + UUID.randomUUID() + ".bin";
		StoredFile gravado = storage.store(chave,
				new ByteArrayInputStream(("conteúdo " + chave).getBytes(StandardCharsets.UTF_8)));
		naOrganizacaoDe(registro,
				() -> writer.attach(registro.id(), new NewRecordFile(tipo, gravado, tipoConteudo, SITE, Instant.now())));
		return gravado;
	}

	private java.util.List<String> auditoria(RecordRef registro, String operacao) {
		return jdbc.queryForList("SELECT resultado FROM auditoria WHERE recurso_id = ? AND operacao = ?", String.class,
				registro.id(), operacao);
	}

	private static Map<String, byte[]> descompactar(byte[] zip) throws IOException {
		Map<String, byte[]> entradas = new LinkedHashMap<>();
		try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
			ZipEntry entrada;
			while ((entrada = input.getNextEntry()) != null) {
				entradas.put(entrada.getName(), input.readAllBytes());
			}
		}
		return entradas;
	}

	private static String sha256(byte[] conteudo) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(conteudo));
	}

}
