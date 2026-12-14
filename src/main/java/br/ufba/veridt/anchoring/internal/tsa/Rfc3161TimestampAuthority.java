package br.ufba.veridt.anchoring.internal.tsa;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.tsp.TimeStampRequest;

import br.ufba.veridt.anchoring.internal.exception.AnchoringUnavailableException;

/**
 * Cliente RFC 3161 por HTTP ({@code application/timestamp-query}). Trocar a TSA gratuita de desenvolvimento por uma
 * credenciada na ICP-Brasil é só mudar o endereço (P18).
 */
public class Rfc3161TimestampAuthority implements TimestampAuthority {

	private final URI url;
	private final Duration timeout;
	private final HttpClient http;
	private final TimestampValidator validator;

	public Rfc3161TimestampAuthority(URI url, Duration timeout, X509CertificateHolder trusted) {
		this.url = url;
		this.timeout = timeout;
		this.http = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build();
		this.validator = new TimestampValidator(trusted);
	}

	@Override
	public TimestampResult timestamp(byte[] sha256) {
		TimeStampRequest request = TimestampValidator.request(sha256);
		HttpResponse<byte[]> response;
		try {
			response = http.send(HttpRequest.newBuilder(url)
				.timeout(timeout)
				.header("Content-Type", "application/timestamp-query")
				.POST(HttpRequest.BodyPublishers.ofByteArray(request.getEncoded()))
				.build(), HttpResponse.BodyHandlers.ofByteArray());
		}
		catch (IOException ex) {
			throw new AnchoringUnavailableException("TSA_INDISPONIVEL", ex);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AnchoringUnavailableException("TSA_INTERROMPIDA", ex);
		}
		if (response.statusCode() != 200) {
			throw new AnchoringUnavailableException("TSA_HTTP_" + response.statusCode());
		}
		return validator.validate(request, response.body());
	}

}
