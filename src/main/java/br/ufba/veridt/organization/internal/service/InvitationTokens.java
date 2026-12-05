package br.ufba.veridt.organization.internal.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/**
 * Token do convite: {@code <id da organização>.<segredo>}. O segredo tem 256 bits aleatórios em Base64 URL-safe, e o
 * banco guarda só o SHA-256 dele, como os tokens do {@code identity}. O ID da organização vem junto porque quem aceita
 * ainda não está nela, e o Row-Level Security só mostra o convite com a organização definida na transação.
 */
final class InvitationTokens {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final int SECRET_BYTES = 32;

	record Parsed(UUID organizationId, String secretHash) {
	}

	private InvitationTokens() {
	}

	/** @return o token para o e-mail e o hash para o banco */
	static String[] issue(UUID organizationId) {
		byte[] bytes = new byte[SECRET_BYTES];
		RANDOM.nextBytes(bytes);
		String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		return new String[] { organizationId + "." + secret, hash(secret) };
	}

	/** Vazio se o token não tem o formato esperado. */
	static Optional<Parsed> parse(String token) {
		if (token == null) {
			return Optional.empty();
		}
		int dot = token.indexOf('.');
		if (dot <= 0 || dot == token.length() - 1) {
			return Optional.empty();
		}
		String rawId = token.substring(0, dot);
		try {
			UUID organizationId = UUID.fromString(rawId);
			if (!organizationId.toString().equals(rawId)) {
				return Optional.empty();
			}
			return Optional.of(new Parsed(organizationId, hash(token.substring(dot + 1))));
		}
		catch (IllegalArgumentException ex) {
			return Optional.empty();
		}
	}

	private static String hash(String secret) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 indisponível", ex);
		}
	}

}
