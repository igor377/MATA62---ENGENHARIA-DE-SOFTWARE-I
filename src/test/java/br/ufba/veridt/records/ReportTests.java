package br.ufba.veridt.records;

import static br.ufba.veridt.shared.tenancy.TenancyTestData.logado;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.web.servlet.MockMvc;

import br.ufba.veridt.TestcontainersConfiguration;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Role;
import br.ufba.veridt.shared.tenancy.TenancyTestData;
import br.ufba.veridt.storage.StoredFile;

/**
 * Relatório do registro (REC-04, REC-08): gerado depois da ancoragem, guardado com SHA-256 e conferido a cada
 * download. Mesma configuração de {@link RecordsWebTests}, então o mesmo contexto.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import({ TestcontainersConfiguration.class, RecordsWebTestBeans.class,
		TenancyTestData.TodosAdministradores.class })
class ReportTests {

	private static final String SITE = "https://exemplo.com/pagina";
	private static final String CPF = "52998224725";

	private final MockMvc mvc;
	private final RecordWriter writer;
	private final RecordsWebTestBeans.TamperableFileStorage storage;
	private final RecordsWebTestBeans.ControllableTimestampAuthority tsa;
	private final JdbcTemplate jdbc;
	private final TenancyTestData.OrganizacoesDeTeste organizacoes;

	private UUID ana;
	private UUID bruno;
	private Instant inicio;

	ReportTests(MockMvc mvc, RecordWriter writer, RecordsWebTestBeans.TamperableFileStorage storage,
			RecordsWebTestBeans.ControllableTimestampAuthority tsa,
			@Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate jdbc,
			TenancyTestData.OrganizacoesDeTeste organizacoes) {
		this.mvc = mvc;
		this.writer = writer;
		this.storage = storage;
		this.tsa = tsa;
		this.jdbc = jdbc;
		this.organizacoes = organizacoes;
	}

	@BeforeEach
	void preparar() {
		ana = UUID.randomUUID();
		bruno = UUID.randomUUID();
		inicio = jdbc.queryForObject("SELECT now()", java.sql.Timestamp.class).toInstant();
	}

	@AfterEach
	void religarAutoridade() {
		tsa.foraDoAr(false);
	}

	@Test
	void relatorioTrazOsCamposDoApendiceAEOsHashes() throws Exception {
		RecordRef registro = iniciar(ana, "Página do processo");
		StoredFile imagem = anexar(registro, RecordFileKind.IMAGEM, "image/png");
		StoredFile video = anexar(registro, RecordFileKind.VIDEO, "video/webm");
		naOrganizacaoDe(registro, () -> writer.complete(registro.id()));
		esperarRelatorio(registro);

		byte[] pdf = mvc.perform(get("/api/records/" + registro.id() + "/report").with(logado(ana)))
			.andExpect(status().isOk())
			.andExpect(header().string("Content-Type", "application/pdf"))
			.andExpect(header().string("Content-Disposition",
					"attachment; filename=\"relatorio-registro-%06d.pdf\"".formatted(registro.number())))
			.andReturn()
			.getResponse()
			.getContentAsByteArray();

		Map<String, Object> guardado = jdbc.queryForMap(
				"SELECT id, sha256, tamanho_bytes FROM relatorio_registro WHERE registro_id = ?", registro.id());
		assertThat(sha256(pdf)).isEqualTo(guardado.get("sha256"));
		assertThat((long) pdf.length).isEqualTo(guardado.get("tamanho_bytes"));
		String texto = texto(pdf);
		assertThat(texto).contains("Página do processo", "ID do relatório: " + guardado.get("id"),
				"ID do registro: " + registro.id(), "Usuário responsável: Ana Souza", "CPF: 529.982.247-25",
				"Site: " + SITE, "Data/hora início:", "Data/hora fim:", "Duração:", "Imagens capturadas: 1",
				"imagem-0001.png", "video-0002.webm", "Site da imagem:", "URL navegada:", "Tamanho:",
				"Carimbo do tempo:", "Ancorado em:", "Autoridade de carimbo:");
		String semEspacos = texto.replaceAll("\\s", "");
		String manifesto = jdbc.queryForObject("SELECT sha256 FROM ancoragem WHERE referencia_id = ?", String.class,
				registro.id());
		assertThat(semEspacos).contains(imagem.sha256(), video.sha256(), manifesto);
		assertThat(auditoria(registro)).containsExactly("RELATORIO_GERADO:SUCESSO", "EXPORTACAO_RELATORIO:SUCESSO");
	}

	@Test
	void relatorioEGeradoUmaVezEOMesmoArquivoVoltaACadaPedido() throws Exception {
		RecordRef registro = iniciar(ana, "Duas vezes");
		anexar(registro, RecordFileKind.IMAGEM, "image/png");
		naOrganizacaoDe(registro, () -> writer.complete(registro.id()));
		esperarRelatorio(registro);

		byte[] primeiro = baixar(registro);
		byte[] segundo = baixar(registro);

		assertThat(segundo).isEqualTo(primeiro);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM relatorio_registro WHERE registro_id = ?", Integer.class,
				registro.id()))
			.isEqualTo(1);
		assertThat(auditoria(registro)).filteredOn(linha -> linha.startsWith("RELATORIO_GERADO")).hasSize(1);
	}

	@Test
	void registroAindaNaoAncoradoTemRelatorioPendenteEZipComAviso() throws Exception {
		tsa.foraDoAr(true);
		RecordRef registro = iniciar(ana, "Sem rede");
		anexar(registro, RecordFileKind.IMAGEM, "image/png");
		naOrganizacaoDe(registro, () -> writer.complete(registro.id()));
		await().pollInterval(Duration.ofMillis(500)).atMost(Duration.ofSeconds(20))
			.until(() -> "TSA_INDISPONIVEL".equals(jdbc.queryForObject(
					"SELECT ultimo_erro FROM ancoragem WHERE referencia_id = ?", String.class, registro.id())));

		mvc.perform(get("/api/records/" + registro.id() + "/report").with(logado(ana)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("RELATORIO_PENDENTE"));
		mvc.perform(get("/api/records/" + registro.id()).with(logado(ana)))
			.andExpect(jsonPath("$.anchoring").value("PENDENTE"))
			.andExpect(jsonPath("$.anchoredAt").doesNotExist());
		byte[] zip = mvc.perform(get("/api/records/" + registro.id() + "/export").with(logado(ana)))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsByteArray();
		assertThat(Zips.entradas(zip).keySet()).contains("ANCORAGEM_PENDENTE.txt")
			.doesNotContain("relatorio.pdf", "VERIFICAR.md", "ancoragem/carimbo.tsr");
	}

	@Test
	void relatorioDeOutraOrganizacaoOuIdInvalidoNaoEEncontrado() throws Exception {
		RecordRef doBruno = iniciar(bruno, "Do Bruno");
		anexar(doBruno, RecordFileKind.IMAGEM, "image/png");
		naOrganizacaoDe(doBruno, () -> writer.complete(doBruno.id()));
		esperarRelatorio(doBruno);

		for (String id : List.of(doBruno.id().toString(), "nao-e-uuid", UUID.randomUUID().toString())) {
			mvc.perform(get("/api/records/" + id + "/report").with(logado(ana)))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("REGISTRO_NAO_ENCONTRADO"));
		}
	}

	@Test
	void relatorioAlteradoNoArmazenamentoNaoESai() throws Exception {
		RecordRef registro = iniciar(ana, "Relatório adulterado");
		anexar(registro, RecordFileKind.IMAGEM, "image/png");
		naOrganizacaoDe(registro, () -> writer.complete(registro.id()));
		esperarRelatorio(registro);
		storage.adulterar(jdbc.queryForObject("SELECT chave_armazenamento FROM relatorio_registro WHERE registro_id = ?",
				String.class, registro.id()));

		mvc.perform(get("/api/records/" + registro.id() + "/report").with(logado(ana)))
			.andExpect(status().isUnprocessableContent())
			.andExpect(header().doesNotExist("Content-Disposition"))
			.andExpect(jsonPath("$.code").value("INTEGRIDADE_VIOLADA"));
		assertThat(jdbc.queryForList("""
				SELECT detalhe FROM auditoria
				WHERE recurso_id = ? AND operacao = 'VERIFICACAO_INTEGRIDADE' AND resultado = 'FALHA'
				""", String.class, registro.id())).containsExactly("RELATORIO_DIVERGENTE");
	}

	@Test
	void membroDaMesmaOrganizacaoComPermissaoDeExportarBaixaORelatorio() throws Exception {
		// CONSULTA tem EXPORTAR_REGISTROS (P13), a permissão que a rota exige.
		UUID escritorio = UUID.randomUUID();
		organizacoes.definir(ana, escritorio, Role.REGISTRADOR);
		organizacoes.definir(bruno, escritorio, Role.CONSULTA);
		RecordRef daAna = iniciar(ana, "Do escritório");
		anexar(daAna, RecordFileKind.IMAGEM, "image/png");
		naOrganizacaoDe(daAna, () -> writer.complete(daAna.id()));
		esperarRelatorio(daAna);

		mvc.perform(get("/api/records/" + daAna.id() + "/report").with(logado(bruno))).andExpect(status().isOk());
	}

	private byte[] baixar(RecordRef registro) throws Exception {
		return mvc.perform(get("/api/records/" + registro.id() + "/report").with(logado(ana)))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsByteArray();
	}

	private void esperarRelatorio(RecordRef registro) {
		await().pollInterval(Duration.ofMillis(500)).atMost(Duration.ofSeconds(20))
			.until(() -> jdbc.queryForObject("SELECT COUNT(*) FROM relatorio_registro WHERE registro_id = ?",
					Integer.class, registro.id()) == 1);
	}

	private RecordRef iniciar(UUID membro, String titulo) {
		UUID organizacao = organizacoes.defaultOrganization(membro).orElseThrow().organizationId();
		return OrganizationContext.callAs(new OrganizationContext(organizacao, Role.ADMINISTRADOR),
				() -> writer.start(organizacao, membro, new NewRecord(titulo, SITE, "Ana Souza", CPF)));
	}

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

	private List<String> auditoria(RecordRef registro) {
		return jdbc.queryForList("""
				SELECT operacao || ':' || resultado FROM auditoria
				WHERE recurso_id = ? AND operacao IN ('RELATORIO_GERADO', 'EXPORTACAO_RELATORIO') AND ocorrido_em >= ?
				ORDER BY ocorrido_em, seq""", String.class, registro.id(), java.sql.Timestamp.from(inicio));
	}

	private static String texto(byte[] pdf) throws Exception {
		try (PDDocument documento = Loader.loadPDF(pdf)) {
			return new PDFTextStripper().getText(documento);
		}
	}

	private static String sha256(byte[] conteudo) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(conteudo));
	}

}
