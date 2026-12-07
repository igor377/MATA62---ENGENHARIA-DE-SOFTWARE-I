package br.ufba.veridt.anchoring;

import static br.ufba.veridt.shared.tenancy.TenancyTestData.logado;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cms.CMSSignedData;
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder;
import org.bouncycastle.tsp.TimeStampToken;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.web.servlet.MockMvc;

import br.ufba.veridt.TestcontainersConfiguration;
import br.ufba.veridt.anchoring.internal.crypto.Pem;
import br.ufba.veridt.anchoring.internal.service.AnchoringWorker;
import br.ufba.veridt.anchoring.internal.service.AuditChainAnchoringTask;
import br.ufba.veridt.anchoring.internal.signer.EphemeralSigner;
import br.ufba.veridt.anchoring.internal.signer.CmsVerification;
import br.ufba.veridt.anchoring.internal.signer.VeridtSigner;
import br.ufba.veridt.records.NewRecord;
import br.ufba.veridt.records.NewRecordFile;
import br.ufba.veridt.records.RecordFileKind;
import br.ufba.veridt.records.RecordRef;
import br.ufba.veridt.records.RecordWriter;
import br.ufba.veridt.records.RecordsWebTestBeans;
import br.ufba.veridt.records.Zips;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Role;
import br.ufba.veridt.shared.tenancy.TenancyTestData;
import br.ufba.veridt.storage.StoredFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Ancoragem de ponta a ponta (ANC-03, ANC-04, ANC-05) com a autoridade de carimbo e a assinatura em memória. Mesma
 * configuração de {@code RecordsWebTests}, então o mesmo contexto.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import({ TestcontainersConfiguration.class, RecordsWebTestBeans.class,
		TenancyTestData.TodosAdministradores.class })
class AnchoringTests {

	private static final String SITE = "https://exemplo.com/pagina";
	private static final Duration ESPERA = Duration.ofSeconds(20);

	private final MockMvc mvc;
	private final RecordWriter writer;
	private final EvidenceAnchoring anchoring;
	private final AnchoringWorker worker;
	private final AuditChainAnchoringTask auditChain;
	private final RecordsWebTestBeans.TamperableFileStorage storage;
	private final RecordsWebTestBeans.ControllableTimestampAuthority tsa;
	private final X509CertificateHolder certificadoVeridt;
	private final JdbcTemplate app;
	private final JdbcTemplate dono;
	private final JsonMapper json;
	private final TenancyTestData.OrganizacoesDeTeste organizacoes;

	AnchoringTests(MockMvc mvc, RecordWriter writer, EvidenceAnchoring anchoring, AnchoringWorker worker,
			AuditChainAnchoringTask auditChain, RecordsWebTestBeans.TamperableFileStorage storage,
			RecordsWebTestBeans.ControllableTimestampAuthority tsa, VeridtSigner signer, JdbcTemplate app,
			@Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate dono, JsonMapper json,
			TenancyTestData.OrganizacoesDeTeste organizacoes) {
		this.mvc = mvc;
		this.writer = writer;
		this.anchoring = anchoring;
		this.worker = worker;
		this.auditChain = auditChain;
		this.storage = storage;
		this.tsa = tsa;
		// O certificado público da Veridt, obtido "por um canal oficial": o do assinante em memória.
		this.certificadoVeridt = ((EphemeralSigner) signer).certificate();
		this.app = app;
		this.dono = dono;
		this.json = json;
		this.organizacoes = organizacoes;
	}

	@AfterEach
	void religarAutoridade() {
		tsa.foraDoAr(false);
	}

	@Test
	void zipDoRegistroAncoradoEVerificadoSoComOConteudoDeleEOCertificadoDaVeridt() throws Exception {
		UUID ana = UUID.randomUUID();
		RecordRef registro = iniciar(ana);
		anexar(registro, RecordFileKind.IMAGEM, "image/png");
		anexar(registro, RecordFileKind.VIDEO, "video/webm");
		naOrganizacaoDe(registro, () -> writer.complete(registro.id()));
		esperarAncorada(registro.id());

		byte[] zip = mvc.perform(get("/api/records/" + registro.id() + "/export").with(logado(ana)))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsByteArray();
		Map<String, byte[]> zipado = Zips.entradas(zip);

		// 1. Os arquivos são os do SHA256SUMS.
		for (String linha : texto(zipado.get("SHA256SUMS")).split("\n")) {
			String[] partes = linha.split("  ");
			assertThat(sha256(zipado.get(partes[1]))).as(partes[1]).isEqualTo(partes[0]);
		}
		// O manifesto carimbado envolve o manifesto.json do ZIP.
		byte[] manifesto = zipado.get("ancoragem/manifesto-evidencia.json");
		JsonNode envelope = json.readTree(manifesto);
		assertThat(envelope.get("evidencia")).isEqualTo(json.readTree(zipado.get("manifesto.json")));
		assertThat(envelope.get("referencia").asString()).isEqualTo(registro.id().toString());

		// 2. O carimbo é do hash do manifesto, assinado pela autoridade cujo certificado está no ZIP.
		TimeStampToken carimbo = new TimeStampToken(new CMSSignedData(zipado.get("ancoragem/carimbo.tsr")));
		assertThat(carimbo.getTimeStampInfo().getMessageImprintDigest())
			.isEqualTo(MessageDigest.getInstance("SHA-256").digest(manifesto));
		X509CertificateHolder autoridade = Pem.read(texto(zipado.get("ancoragem/certificados/autoridade-carimbo.pem")))
			.getFirst();
		carimbo.validate(new JcaSimpleSignerInfoVerifierBuilder().build(autoridade));

		// 3. A Veridt assinou a declaração, que aponta para este manifesto e este carimbo.
		byte[] declaracao = zipado.get("ancoragem/declaracao.json");
		assertThat(CmsVerification.verify(declaracao, zipado.get("ancoragem/declaracao.p7s")))
			.isEqualTo(certificadoVeridt);
		assertThat(Pem.read(texto(zipado.get("ancoragem/certificados/veridt.pem")))).contains(certificadoVeridt);
		JsonNode declarado = json.readTree(declaracao);
		assertThat(declarado.get("manifestoSha256").asString()).isEqualTo(sha256(manifesto));
		assertThat(declarado.get("carimboSha256").asString()).isEqualTo(sha256(zipado.get("ancoragem/carimbo.tsr")));
		assertThat(declarado.get("organizacao").asString()).isEqualTo(organizacaoDe(registro).toString());
		assertThat(declarado.get("instalacao").asString()).isEqualTo("veridt-dev");
		assertThat(declarado.get("versaoSoftware").asString()).isNotBlank();
		assertThat(texto(zipado.get("VERIFICAR.md"))).contains("openssl ts -verify", "openssl cms -verify");

		// Qualquer arquivo trocado muda o manifesto e o carimbo deixa de conferir.
		byte[] adulterado = texto(manifesto).replace(registro.id().toString(), UUID.randomUUID().toString())
			.getBytes(StandardCharsets.UTF_8);
		assertThat(carimbo.getTimeStampInfo().getMessageImprintDigest())
			.isNotEqualTo(MessageDigest.getInstance("SHA-256").digest(adulterado));
		assertThatThrownBy(() -> CmsVerification.verify(adulterado, zipado.get("ancoragem/declaracao.p7s")))
			.isInstanceOf(IllegalArgumentException.class);

		mvc.perform(get("/api/records/" + registro.id()).with(logado(ana)))
			.andExpect(jsonPath("$.anchoring").value("ANCORADA"))
			.andExpect(jsonPath("$.anchoredAt").exists());
		assertThat(dono.queryForList("""
				SELECT resultado FROM auditoria
				WHERE operacao = 'EVIDENCIA_ANCORADA' AND recurso_id = ? AND organizacao_id = ?
				""", String.class, registro.id(), organizacaoDe(registro))).containsExactly("SUCESSO");
	}

	@Test
	void semAutoridadeDeCarimboOCapturadoConcluiEFicaPendenteAteATentativaSeguinte() {
		tsa.foraDoAr(true);
		// A rodada agendada passa pelas organizações cadastradas (P16): esta precisa existir de verdade.
		RecordRef registro = iniciar(membroDeEscritorioReal());
		anexar(registro, RecordFileKind.IMAGEM, "image/png");
		naOrganizacaoDe(registro, () -> writer.complete(registro.id()));

		assertThat(dono.queryForObject("SELECT status FROM registro WHERE id = ?", String.class, registro.id()))
			.isEqualTo("CONCLUIDO");
		await().pollInterval(Duration.ofMillis(500)).atMost(ESPERA)
			.until(() -> "TSA_INDISPONIVEL".equals(dono.queryForObject(
					"SELECT ultimo_erro FROM ancoragem WHERE referencia_id = ?", String.class, registro.id())));
		Map<String, Object> pendente = dono.queryForMap(
				"SELECT estado, tentativas, proxima_tentativa_em > now() AS espera FROM ancoragem WHERE referencia_id = ?",
				registro.id());
		assertThat(pendente).containsEntry("estado", "PENDENTE").containsEntry("tentativas", 1)
			.containsEntry("espera", true);

		tsa.foraDoAr(false);
		// A espera já passou (sem aguardar o intervalo real).
		dono.update("UPDATE ancoragem SET proxima_tentativa_em = now() - interval '1 second' WHERE referencia_id = ?",
				registro.id());
		worker.retryPending();

		esperarAncorada(registro.id());
		assertThat(dono.queryForObject("SELECT ultimo_erro FROM ancoragem WHERE referencia_id = ?", String.class,
				registro.id()))
			.isNull();
	}

	@Test
	void ancoragemSoApareceNaOrganizacaoDoRegistroENaoMudaDepoisDeConcluida() {
		RecordRef registro = iniciar(UUID.randomUUID());
		anexar(registro, RecordFileKind.IMAGEM, "image/png");
		naOrganizacaoDe(registro, () -> writer.complete(registro.id()));
		esperarAncorada(registro.id());
		AnchorSubject assunto = AnchorSubject.record(registro.id());

		assertThat(OrganizationContext.callAs(new OrganizationContext(organizacaoDe(registro), Role.CONSULTA),
				() -> anchoring.find(assunto)))
			.hasValueSatisfying(prova -> assertThat(prova.anchored()).isTrue());
		assertThat(OrganizationContext.callAs(new OrganizationContext(UUID.randomUUID(), Role.ADMINISTRADOR),
				() -> anchoring.find(assunto)))
			.isEmpty();
		assertThat(anchoring.find(assunto)).isEmpty();

		assertThatThrownBy(() -> dono.update("UPDATE ancoragem SET sha256 = repeat('0', 64) WHERE referencia_id = ?",
				registro.id()))
			.isInstanceOf(DataAccessException.class);
		// A aplicação não tem DELETE na tabela (V19).
		assertThatThrownBy(() -> app.update("DELETE FROM ancoragem WHERE referencia_id = ?", registro.id()))
			.isInstanceOf(DataAccessException.class);
	}

	@Test
	void cabecaDaCadeiaDeAuditoriaEAncoradaERecalcularACadeiaEDetectado() {
		auditChain.run();
		Map<String, Object> ancorada = await().pollInterval(Duration.ofMillis(500)).atMost(ESPERA).until(() -> dono.queryForList("""
				SELECT referencia_id, CAST(convert_from(manifesto, 'UTF8') AS jsonb) -> 'evidencia' ->> 'seq' AS seq
				FROM ancoragem
				WHERE tipo = 'CADEIA_AUDITORIA' AND organizacao_id IS NULL AND estado = 'ANCORADA'
				ORDER BY solicitada_em DESC LIMIT 1""").stream().findFirst().orElse(null),
				linha -> linha != null);
		long seq = Long.parseLong((String) ancorada.get("seq"));
		assertThat(auditChain.verify(null)).isEmpty();

		String original = dono.queryForObject("SELECT hash FROM auditoria WHERE organizacao_id IS NULL AND seq = ?",
				String.class, seq);
		comTriggerDesligada(() -> dono.update(
				"UPDATE auditoria SET hash = repeat('0', 64) WHERE organizacao_id IS NULL AND seq = ?", seq));
		try {
			assertThat(auditChain.verify(null)).contains(seq);
		}
		finally {
			// Desfaz a adulteração: as outras classes do mesmo contexto usam o mesmo banco.
			comTriggerDesligada(() -> dono.update(
					"UPDATE auditoria SET hash = ? WHERE organizacao_id IS NULL AND seq = ?", original, seq));
		}
		assertThat(dono.queryForList("""
				SELECT detalhe FROM auditoria
				WHERE operacao = 'VERIFICACAO_AUDITORIA' AND resultado = 'FALHA' AND organizacao_id IS NULL
				""", String.class)).contains("ANCORAGEM_DIVERGE:INSTALACAO:" + seq);
		assertThat(auditChain.verify(null)).isEmpty();
	}

	private void comTriggerDesligada(Runnable alteracao) {
		TestcontainersConfiguration.transacaoDoDono(dono).executeWithoutResult(status -> {
			dono.execute("ALTER TABLE auditoria DISABLE TRIGGER auditoria_somente_insercao_trg");
			alteracao.run();
			dono.execute("ALTER TABLE auditoria ENABLE TRIGGER auditoria_somente_insercao_trg");
		});
	}

	private void esperarAncorada(UUID registro) {
		await().pollInterval(Duration.ofMillis(500)).atMost(ESPERA)
			.until(() -> "ANCORADA".equals(dono.queryForObject(
					"SELECT estado FROM ancoragem WHERE tipo = 'REGISTRO' AND referencia_id = ?", String.class,
					registro)));
	}

	private RecordRef iniciar(UUID membro) {
		UUID organizacao = organizacoes.defaultOrganization(membro).orElseThrow().organizationId();
		return OrganizationContext.callAs(new OrganizationContext(organizacao, Role.ADMINISTRADOR),
				() -> writer.start(organizacao, membro, new NewRecord("Para ancorar", SITE, "Ana Souza")));
	}

	/** Escritório gravado no banco com um administrador (a verificação da V9 roda no commit). */
	private UUID membroDeEscritorioReal() {
		UUID organizacao = UUID.randomUUID();
		UUID admin = UUID.randomUUID();
		TestcontainersConfiguration.transacaoDoDono(dono).executeWithoutResult(status -> {
			dono.update("INSERT INTO usuario (id, nome_completo, email, senha_hash, cpf, tipo, criado_em) "
					+ "VALUES (?, 'Teste', ?, 'hash', ?, 'COMUM', now())", admin, admin + "@exemplo.com",
					String.format("%011d", Math.floorMod(admin.getLeastSignificantBits(), 100_000_000_000L)));
			dono.update("INSERT INTO organizacao (id, tipo, nome, criado_em) VALUES (?, 'ESCRITORIO', 'Ancoragem', now())",
					organizacao);
			dono.update("INSERT INTO membro_organizacao (id, organizacao_id, usuario_id, papel, entrou_em) "
					+ "VALUES (?, ?, ?, 'ADMINISTRADOR', now())", UUID.randomUUID(), organizacao, admin);
		});
		organizacoes.definir(admin, organizacao, Role.ADMINISTRADOR);
		return admin;
	}

	private UUID organizacaoDe(RecordRef registro) {
		return dono.queryForObject("SELECT organizacao_id FROM registro WHERE id = ?", UUID.class, registro.id());
	}

	private void naOrganizacaoDe(RecordRef registro, Runnable tarefa) {
		OrganizationContext.runAs(new OrganizationContext(organizacaoDe(registro), Role.ADMINISTRADOR), tarefa);
	}

	private StoredFile anexar(RecordRef registro, RecordFileKind tipo, String tipoConteudo) {
		String chave = registro.storagePrefix() + UUID.randomUUID() + ".bin";
		StoredFile gravado = storage.store(chave,
				new ByteArrayInputStream(("conteúdo " + chave).getBytes(StandardCharsets.UTF_8)));
		naOrganizacaoDe(registro,
				() -> writer.attach(registro.id(), new NewRecordFile(tipo, gravado, tipoConteudo, SITE, Instant.now())));
		return gravado;
	}

	private static String texto(byte[] conteudo) {
		return new String(conteudo, StandardCharsets.UTF_8);
	}

	private static String sha256(byte[] conteudo) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(conteudo));
	}

}
