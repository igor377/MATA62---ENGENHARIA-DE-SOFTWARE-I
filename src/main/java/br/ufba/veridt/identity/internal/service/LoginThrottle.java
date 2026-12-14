package br.ufba.veridt.identity.internal.service;

import br.ufba.veridt.shared.ratelimit.AttemptLimiter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import br.ufba.veridt.identity.internal.config.RateLimitProperties;
import br.ufba.veridt.identity.internal.domain.User;
import br.ufba.veridt.shared.audit.AuditContext;
import org.springframework.stereotype.Component;

/**
 * Limita senhas erradas no login, por conta e por endereço (FIM-04). A tentativa é contada antes de conferir a senha,
 * para pedidos simultâneos não passarem do limite, e devolvida quando a senha está certa. Vale igual para e-mail
 * cadastrado ou não: a resposta não revela quem tem conta.
 */
@Component
class LoginThrottle {

	private final AttemptLimiter limiter;
	private final RateLimitProperties properties;

	LoginThrottle(AttemptLimiter limiter, RateLimitProperties properties) {
		this.limiter = limiter;
		this.properties = properties;
	}

	/** Conta a tentativa; se algum limite estourou, nada fica contado e a decisão recusada volta. */
	AttemptLimiter.Decision acquire(String email) {
		List<String> counted = new ArrayList<>();
		for (Limit limit : limits(email)) {
			AttemptLimiter.Decision decision = limiter.acquire(limit.key(), limit.max(), properties.loginWindow());
			if (!decision.allowed()) {
				counted.forEach(limiter::release);
				return decision;
			}
			counted.add(limit.key());
		}
		return new AttemptLimiter.Decision(true, false, Duration.ZERO);
	}

	/** Senha certa: os erros da conta neste endereço são esquecidos, e a tentativa não conta nos demais limites. */
	void succeeded(String email) {
		List<Limit> limits = limits(email);
		limiter.reset(limits.getFirst().key());
		limits.stream().skip(1).forEach(limit -> limiter.release(limit.key()));
	}

	private record Limit(String key, int max) {
	}

	private List<Limit> limits(String email) {
		String account = User.normalizeEmail(email);
		String address = clientAddress();
		return List.of(
				new Limit("login:conta-endereco:" + account + "|" + address, properties.loginPerAccountAndAddress()),
				new Limit("login:endereco:" + address, properties.loginPerAddress()),
				new Limit("login:conta:" + account, properties.loginPerAccount()));
	}

	/** O mesmo endereço da auditoria, que só confia no X-Forwarded-For de proxy conhecido. */
	static String clientAddress() {
		AuditContext context = AuditContext.current();
		return context == null || context.clientIp() == null ? "desconhecido" : context.clientIp();
	}

}
