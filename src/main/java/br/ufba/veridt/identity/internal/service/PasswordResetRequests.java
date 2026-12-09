package br.ufba.veridt.identity.internal.service;

import br.ufba.veridt.shared.ratelimit.AttemptLimiter;
import java.time.Duration;

import br.ufba.veridt.identity.internal.config.RateLimitProperties;
import br.ufba.veridt.identity.internal.domain.User;
import br.ufba.veridt.shared.error.exception.TooManyRequestsException;
import org.springframework.stereotype.Service;

/**
 * Entrada pública do pedido de redefinição, com os limites contra enxurrada de e-mails (FIM-04). O limite por e-mail é
 * silencioso (a resposta continua 202) e não consulta o banco, para não revelar quem tem conta.
 */
@Service
public class PasswordResetRequests {

	private static final Duration HOUR = Duration.ofHours(1);

	private final PasswordResetService passwordResetService;
	private final AttemptLimiter limiter;
	private final RateLimitProperties properties;

	public PasswordResetRequests(PasswordResetService passwordResetService, AttemptLimiter limiter,
			RateLimitProperties properties) {
		this.passwordResetService = passwordResetService;
		this.limiter = limiter;
		this.properties = properties;
	}

	public void request(String email) {
		AttemptLimiter.Decision address = limiter.acquire("redefinicao:endereco:" + LoginThrottle.clientAddress(),
				properties.resetPerAddressPerHour(), HOUR);
		if (!address.allowed()) {
			throw new TooManyRequestsException(address.retryAfter());
		}
		String account = User.normalizeEmail(email);
		if (limiter.acquire("redefinicao:intervalo:" + account, 1, properties.resetInterval()).allowed()
				&& limiter.acquire("redefinicao:conta:" + account, properties.resetPerAccountPerHour(), HOUR)
					.allowed()) {
			passwordResetService.requestReset(email);
		}
	}

}
