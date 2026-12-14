package br.ufba.veridt.anchoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder;
import org.bouncycastle.tsp.TimeStampToken;
import org.bouncycastle.cms.CMSSignedData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import br.ufba.veridt.anchoring.internal.crypto.SelfSigned;
import br.ufba.veridt.anchoring.internal.exception.AnchoringRefusedException;
import br.ufba.veridt.anchoring.internal.exception.AnchoringUnavailableException;
import br.ufba.veridt.anchoring.internal.service.Hashes;
import br.ufba.veridt.anchoring.internal.signer.CmsVerification;
import br.ufba.veridt.anchoring.internal.signer.EphemeralSigner;
import br.ufba.veridt.anchoring.internal.signer.LocalKeySigner;
import br.ufba.veridt.anchoring.internal.signer.RemoteSigner;
import br.ufba.veridt.anchoring.internal.signer.SignatureResult;
import br.ufba.veridt.anchoring.internal.tsa.LocalTimestampAuthority;
import br.ufba.veridt.anchoring.internal.tsa.Rfc3161TimestampAuthority;
import br.ufba.veridt.anchoring.internal.tsa.TimestampResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Carimbo do tempo (ANC-01) e assinatura da Veridt (ANC-02, ANC-06) sem banco, contra servidores HTTP locais que fazem
 * o papel da autoridade de carimbo e do serviço de assinatura.
 */
class AnchoringCryptoTests {

	private static final byte[] MANIFESTO = "{\"evidencia\":\"teste\"}".getBytes(StandardCharsets.UTF_8);

	private final JsonMapper json = JsonMapper.builder().build();

	private final LocalTimestampAuthority autoridade = new LocalTimestampAuthority();

	private HttpServer servidor;

	/** O que o servidor responde no próximo pedido. */
	private final AtomicReference<Resposta> resposta = new AtomicReference<>();

	private final AtomicReference<Pedido> ultimoPedido = new AtomicReference<>();

	@FunctionalInterface
	interface Resposta {

		void responder(HttpExchange troca, byte[] corpo) throws IOException;

	}

	record Pedido(String autorizacao, String tipo, byte[] corpo) {
	}

	@BeforeEach
	void subirServidor() throws IOException {
		servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		servidor.createContext("/", troca -> {
			byte[] corpo = troca.getRequestBody().readAllBytes();
			ultimoPedido.set(new Pedido(troca.getRequestHeaders().getFirst("Authorization"),
					troca.getRequestHeaders().getFirst("Content-Type"), corpo));
			resposta.get().responder(troca, corpo);
		});
		servidor.start();
	}

	@AfterEach
	void pararServidor() {
		servidor.stop(0);
	}

	@Test
	void carimboDaAutoridadeLocalConfereComOHash() throws Exception {
		TimestampResult carimbo = autoridade.timestamp(Hashes.sha256(MANIFESTO));

		TimeStampToken token = new TimeStampToken(new CMSSignedData(carimbo.token()));
		assertThat(token.getTimeStampInfo().getMessageImprintDigest()).isEqualTo(Hashes.sha256(MANIFESTO));
		token.validate(new JcaSimpleSignerInfoVerifierBuilder().build(autoridade.certificate()));
		assertThat(carimbo.time()).isBetween(Instant.now().minusSeconds(60), Instant.now().plusSeconds(5));
		assertThat(carimbo.certificatesPem()).startsWith("-----BEGIN CERTIFICATE-----");
	}

	@Test
	void clienteRfc3161AceitaCarimboValidoEEnviaSoOHash() {
		resposta.set((troca, corpo) -> responder(troca, 200, autoridade.respond(corpo)));

		TimestampResult carimbo = tsa(autoridade.certificate()).timestamp(Hashes.sha256(MANIFESTO));

		assertThat(carimbo.authority()).contains("Autoridade de carimbo de teste");
		assertThat(ultimoPedido.get().tipo()).isEqualTo("application/timestamp-query");
		// O pedido carrega o hash, nunca o conteúdo.
		assertThat(new String(ultimoPedido.get().corpo(), StandardCharsets.ISO_8859_1)).doesNotContain("evidencia");
	}

	@Test
	void carimboDeOutroHashDeAutoridadeNaoConfiavelOuServidorForaSaoRecusados() {
		// A autoridade carimba outro hash (resposta trocada no caminho).
		resposta.set((troca, corpo) -> {
			byte[] outro = br.ufba.veridt.anchoring.internal.tsa.TestRequests.forDigest(Hashes.sha256(new byte[] { 1 }));
			responder(troca, 200, autoridade.respond(outro));
		});
		assertThatThrownBy(() -> tsa(null).timestamp(Hashes.sha256(MANIFESTO)))
			.isInstanceOf(AnchoringUnavailableException.class)
			.hasMessage("CARIMBO_NAO_CONFERE");

		resposta.set((troca, corpo) -> responder(troca, 200, autoridade.respond(corpo)));
		X509CertificateHolder outraAutoridade = new LocalTimestampAuthority().certificate();
		assertThatThrownBy(() -> tsa(outraAutoridade).timestamp(Hashes.sha256(MANIFESTO)))
			.hasMessage("CARIMBO_DE_AUTORIDADE_NAO_CONFIAVEL");

		resposta.set((troca, corpo) -> responder(troca, 500, new byte[0]));
		assertThatThrownBy(() -> tsa(null).timestamp(Hashes.sha256(MANIFESTO))).hasMessage("TSA_HTTP_500");

		resposta.set((troca, corpo) -> responder(troca, 200, "não é carimbo".getBytes(StandardCharsets.UTF_8)));
		assertThatThrownBy(() -> tsa(null).timestamp(Hashes.sha256(MANIFESTO))).hasMessage("CARIMBO_MALFORMADO");

		servidor.stop(0);
		assertThatThrownBy(() -> tsa(null).timestamp(Hashes.sha256(MANIFESTO))).hasMessage("TSA_INDISPONIVEL");
	}

	@Test
	void assinaturaLocalEFalsaConferemSoComODocumentoAssinado(@TempDir Path pasta) throws Exception {
		SelfSigned veridt = SelfSigned.create("Veridt", KeyPurposeId.id_kp_codeSigning);
		Path pkcs12 = pasta.resolve("veridt.p12");
		KeyStore keystore = KeyStore.getInstance("PKCS12");
		keystore.load(null, null);
		keystore.setKeyEntry("veridt", veridt.keys().getPrivate(), "senha".toCharArray(), new Certificate[] {
				new JcaX509CertificateConverter().getCertificate(veridt.certificate()) });
		try (OutputStream saida = Files.newOutputStream(pkcs12)) {
			keystore.store(saida, "senha".toCharArray());
		}

		SignatureResult local = new LocalKeySigner(pkcs12, "senha".toCharArray()).sign(MANIFESTO);
		SignatureResult falsa = new EphemeralSigner().sign(MANIFESTO);

		assertThat(CmsVerification.verify(MANIFESTO, local.signature())).isEqualTo(veridt.certificate());
		assertThat(CmsVerification.verify(MANIFESTO, falsa.signature())).isNotNull();
		assertThatThrownBy(() -> CmsVerification.verify("outro".getBytes(StandardCharsets.UTF_8), local.signature()))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void servicoRemotoRecebeDeclaracaoVersaoEInstalacaoComACredencial() throws Exception {
		EphemeralSigner veridt = new EphemeralSigner();
		resposta.set((troca, corpo) -> {
			JsonNode pedido = json.readTree(corpo);
			byte[] declaracao = Base64.getDecoder().decode(pedido.get("declaracao").asString());
			SignatureResult assinatura = veridt.sign(declaracao);
			responder(troca, 200, json.writeValueAsBytes(Map.of("assinatura",
					Base64.getEncoder().encodeToString(assinatura.signature()), "certificados",
					List.of(assinatura.certificatesPem()))));
		});

		SignatureResult resultado = remoto().sign(MANIFESTO);

		assertThat(CmsVerification.verify(MANIFESTO, resultado.signature())).isEqualTo(veridt.certificate());
		assertThat(ultimoPedido.get().autorizacao()).isEqualTo("Bearer credencial-da-instalacao");
		JsonNode corpo = json.readTree(ultimoPedido.get().corpo());
		assertThat(corpo.get("versaoSoftware").asString()).isEqualTo("1.2.3");
		assertThat(corpo.get("instalacao").asString()).isEqualTo("instalacao-teste");
	}

	@Test
	void servicoRemotoQueRecusaAVersaoOuDevolveAssinaturaDeOutraCoisa() {
		resposta.set((troca, corpo) -> responder(troca, 422,
				"{\"codigo\":\"VERSAO_NAO_SUPORTADA\"}".getBytes(StandardCharsets.UTF_8)));
		assertThatThrownBy(() -> remoto().sign(MANIFESTO)).isInstanceOf(AnchoringRefusedException.class)
			.hasMessage("VERSAO_NAO_SUPORTADA");

		resposta.set((troca, corpo) -> responder(troca, 403, new byte[0]));
		assertThatThrownBy(() -> remoto().sign(MANIFESTO)).isInstanceOf(AnchoringRefusedException.class)
			.hasMessage("ASSINATURA_NAO_AUTORIZADA");

		resposta.set((troca, corpo) -> {
			SignatureResult outra = new EphemeralSigner().sign("outra coisa".getBytes(StandardCharsets.UTF_8));
			responder(troca, 200, json.writeValueAsBytes(Map.of("assinatura",
					Base64.getEncoder().encodeToString(outra.signature()), "certificados", List.of())));
		});
		assertThatThrownBy(() -> remoto().sign(MANIFESTO)).isNotInstanceOf(AnchoringRefusedException.class)
			.hasMessage("ASSINATURA_INVALIDA");

		resposta.set((troca, corpo) -> responder(troca, 503, new byte[0]));
		assertThatThrownBy(() -> remoto().sign(MANIFESTO)).hasMessage("ASSINATURA_HTTP_503");
	}

	private Rfc3161TimestampAuthority tsa(X509CertificateHolder confiavel) {
		return new Rfc3161TimestampAuthority(endereco(), Duration.ofSeconds(5), confiavel);
	}

	private RemoteSigner remoto() {
		return new RemoteSigner(endereco(), "credencial-da-instalacao", Duration.ofSeconds(5), "1.2.3",
				"instalacao-teste", json);
	}

	private URI endereco() {
		return URI.create("http://127.0.0.1:" + servidor.getAddress().getPort() + "/");
	}

	private static void responder(HttpExchange troca, int status, byte[] corpo) throws IOException {
		troca.sendResponseHeaders(status, corpo.length == 0 ? -1 : corpo.length);
		if (corpo.length > 0) {
			try (OutputStream saida = troca.getResponseBody()) {
				saida.write(corpo);
			}
		}
		troca.close();
	}

}
