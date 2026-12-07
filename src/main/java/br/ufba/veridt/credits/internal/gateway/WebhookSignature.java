package br.ufba.veridt.credits.internal.gateway;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Autenticidade da notificação do Mercado Pago (CRE-05). O cabeçalho {@code x-signature} traz
 * {@code ts=<segundos ou milissegundos>,v1=<hex>}, em que {@code v1} é o HMAC-SHA256, com o segredo do webhook, do
 * manifesto {@code id:<data.id>;request-id:<x-request-id>;ts:<ts>;}. A comparação é em tempo constante e o
 * {@code ts} precisa estar perto do relógio da instalação, para uma notificação capturada não ser reaproveitada depois.
 */
public final class WebhookSignature {

	private final byte[] secret;
	private final Duration tolerance;

	public WebhookSignature(String secret, Duration tolerance) {
		this.secret = secret.getBytes(StandardCharsets.UTF_8);
		this.tolerance = tolerance;
	}

	/** @param dataId ID do recurso notificado; o Mercado Pago o usa em minúsculas no manifesto */
	public boolean valid(String header, String requestId, String dataId, Instant now) {
		if (header == null || dataId == null || dataId.isBlank()) {
			return false;
		}
		String ts = null;
		String v1 = null;
		for (String part : header.split(",")) {
			String[] pair = part.strip().split("=", 2);
			if (pair.length == 2 && pair[0].equals("ts")) {
				ts = pair[1].strip();
			}
			else if (pair.length == 2 && pair[0].equals("v1")) {
				v1 = pair[1].strip().toLowerCase(Locale.ROOT);
			}
		}
		if (ts == null || v1 == null || !ts.matches("[0-9]{1,16}") || !v1.matches("[0-9a-f]{64}")) {
			return false;
		}
		if (!recent(Long.parseLong(ts), now)) {
			return false;
		}
		StringBuilder manifest = new StringBuilder("id:").append(dataId.toLowerCase(Locale.ROOT)).append(';');
		if (requestId != null && !requestId.isBlank()) {
			manifest.append("request-id:").append(requestId).append(';');
		}
		manifest.append("ts:").append(ts).append(';');
		return MessageDigest.isEqual(hmac(manifest.toString()), HexFormat.of().parseHex(v1));
	}

	/** Gera o cabeçalho, como o Mercado Pago faria (usado pelos testes e pelo servidor simulado). */
	public String header(String requestId, String dataId, long ts) {
		String manifest = "id:" + dataId.toLowerCase(Locale.ROOT) + ";request-id:" + requestId + ";ts:" + ts + ";";
		return "ts=" + ts + ",v1=" + HexFormat.of().formatHex(hmac(manifest));
	}

	/** O Mercado Pago já mandou o {@code ts} em segundos e em milissegundos: aceita os dois. */
	private boolean recent(long ts, Instant now) {
		Instant sent = ts > 100_000_000_000L ? Instant.ofEpochMilli(ts) : Instant.ofEpochSecond(ts);
		return Duration.between(sent, now).abs().compareTo(tolerance) <= 0;
	}

	private byte[] hmac(String manifest) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(secret, "HmacSHA256"));
			return mac.doFinal(manifest.getBytes(StandardCharsets.UTF_8));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("HMAC-SHA256 indisponível", ex);
		}
	}

	@Override
	public String toString() {
		return "WebhookSignature[oculto]";
	}

}
