package br.ufba.veridt.anchoring.internal.signer;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import br.ufba.veridt.anchoring.internal.exception.AnchoringRefusedException;
import br.ufba.veridt.anchoring.internal.exception.AnchoringUnavailableException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Cliente do serviço de assinatura da Veridt (P17, modo dedicado). Contrato definido nesta fase, pendente de
 * confirmação na aula:
 * <ul>
 * <li>{@code POST {url}/v1/assinaturas} com {@code Authorization: Bearer <credencial da instalação>} e corpo
 * {@code {"declaracao": base64, "versaoSoftware": "...", "instalacao": "..."}};</li>
 * <li>200: {@code {"assinatura": base64 do CMS destacado, "certificados": ["PEM", ...]}};</li>
 * <li>422 {@code {"codigo": "VERSAO_NAO_SUPORTADA"}} (ANC-06) ou outro código: recusa;</li>
 * <li>401/403: credencial da instalação recusada (certificado revogado, contrato encerrado);</li>
 * <li>qualquer outra resposta ou falha de rede: indisponível, tenta de novo depois.</li>
 * </ul>
 * O serviço também é quem conta o consumo, base do faturamento do modo dedicado (P19). A assinatura devolvida é
 * conferida contra a declaração antes de ser aceita.
 */
public class RemoteSigner implements VeridtSigner {

	private final URI endpoint;
	private final String token;
	private final Duration timeout;
	private final String softwareVersion;
	private final String installationId;
	private final JsonMapper json;
	private final HttpClient http;

	public RemoteSigner(URI url, String token, Duration timeout, String softwareVersion, String installationId,
			JsonMapper json) {
		this.endpoint = URI.create(url.toString().replaceAll("/+$", "") + "/v1/assinaturas");
		this.token = token;
		this.timeout = timeout;
		this.softwareVersion = softwareVersion;
		this.installationId = installationId;
		this.json = json;
		this.http = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build();
	}

	@Override
	public SignatureResult sign(byte[] content) {
		Map<String, String> body = new LinkedHashMap<>();
		body.put("declaracao", Base64.getEncoder().encodeToString(content));
		body.put("versaoSoftware", softwareVersion);
		body.put("instalacao", installationId);
		HttpResponse<byte[]> response;
		try {
			response = http.send(HttpRequest.newBuilder(endpoint)
				.timeout(timeout)
				.header("Authorization", "Bearer " + token)
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)))
				.build(), HttpResponse.BodyHandlers.ofByteArray());
		}
		catch (IOException ex) {
			throw new AnchoringUnavailableException("ASSINATURA_INDISPONIVEL", ex);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AnchoringUnavailableException("ASSINATURA_INTERROMPIDA", ex);
		}
		return switch (response.statusCode()) {
			case 200 -> accept(content, response.body());
			case 401, 403 -> throw new AnchoringRefusedException("ASSINATURA_NAO_AUTORIZADA");
			case 422 -> throw new AnchoringRefusedException(code(response.body()));
			default -> throw new AnchoringUnavailableException("ASSINATURA_HTTP_" + response.statusCode());
		};
	}

	private SignatureResult accept(byte[] content, byte[] body) {
		try {
			JsonNode node = json.readTree(body);
			byte[] signature = Base64.getDecoder().decode(node.path("assinatura").asString());
			List<String> certificates = node.path("certificados").valueStream().map(JsonNode::asString).toList();
			CmsVerification.verify(content, signature);
			return new SignatureResult(signature, String.join("", certificates));
		}
		catch (JacksonException | IllegalArgumentException ex) {
			throw new AnchoringUnavailableException("ASSINATURA_INVALIDA", ex);
		}
	}

	private String code(byte[] body) {
		try {
			String code = json.readTree(body).path("codigo").asString();
			// Só códigos curtos em maiúsculas viram detalhe da auditoria: nada do que o serviço mandar além disso.
			return code.matches("[A-Z_]{1,60}") ? code : "ASSINATURA_RECUSADA";
		}
		catch (JacksonException ex) {
			return "ASSINATURA_RECUSADA";
		}
	}

	@Override
	public String toString() {
		return "RemoteSigner[" + endpoint + "]";
	}

}
