package br.ufba.veridt.capture.internal.security;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import br.ufba.veridt.capture.internal.config.CaptureProperties;
import br.ufba.veridt.capture.internal.exception.UrlNotAllowedException;

/**
 * Bloqueio de SSRF (CAP-02): a captura só abre {@code http}/{@code https} em endereços públicos. O nome é resolvido e
 * todos os endereços precisam ser públicos; vale para a URL inicial, para a navegação pedida ao vivo e, no motor real,
 * para cada requisição do navegador (redirecionamentos, links e subrecursos).
 * <p>
 * Risco residual: o navegador resolve o nome de novo, então um DNS que muda de resposta entre as duas consultas (DNS
 * rebinding) pode escapar. A mitigação definitiva é bloquear a rede interna na saída do container (implantação).
 */
@Component
public class UrlGuard {

	/** Resolve um nome em todos os seus endereços. Substituível nos testes. */
	@FunctionalInterface
	public interface HostResolver {

		InetAddress[] resolve(String host) throws UnknownHostException;

	}

	private static final Pattern NUMERIC_HOST = Pattern
		.compile("(0x[0-9a-f]*|[0-9]+)(\\.(0x[0-9a-f]*|[0-9]+)){0,3}\\.?", Pattern.CASE_INSENSITIVE);
	private static final Pattern CANONICAL_IPV4 = Pattern
		.compile("(25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])(\\.(25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])){3}");

	private final HostResolver resolver;
	private final boolean allowPrivateNetworks;

	public UrlGuard(HostResolver resolver, CaptureProperties properties) {
		this.resolver = resolver;
		this.allowPrivateNetworks = properties.allowPrivateNetworks();
	}

	/**
	 * Confere a URL pedida pelo usuário.
	 *
	 * @throws UrlNotAllowedException se o esquema não for http/https, o endereço não resolver ou for interno
	 */
	public URI check(String url) {
		URI uri = parse(url);
		if (uri == null || !isAllowed(uri)) {
			throw new UrlNotAllowedException();
		}
		return uri;
	}

	/** Versão sem exceção, para a interceptação das requisições do navegador. */
	public boolean isAllowed(String url) {
		URI uri = parse(url);
		return uri != null && isAllowed(uri);
	}

	public boolean isAllowed(URI uri) {
		String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
		if (!scheme.equals("http") && !scheme.equals("https")) {
			return false;
		}
		String host = uri.getHost();
		if (host == null || host.isBlank()) {
			return false;
		}
		if (allowPrivateNetworks) {
			return true;
		}
		// O navegador lê 2130706433, 0x7f000001 e 010.0.0.1 como IPv4 (127.0.0.1 e 8.0.0.1); o Java não, e mandaria ao DNS.
		if (NUMERIC_HOST.matcher(host).matches() && !CANONICAL_IPV4.matcher(host).matches()) {
			return false;
		}
		try {
			InetAddress[] addresses = resolver.resolve(host);
			if (addresses == null || addresses.length == 0) {
				return false;
			}
			for (InetAddress address : addresses) {
				if (isInternal(address)) {
					return false;
				}
			}
			return true;
		}
		catch (UnknownHostException ex) {
			return false;
		}
	}

	/** Endereços que a captura nunca alcança: locais, privados, reservados e de metadados de nuvem. */
	public static boolean isInternal(InetAddress address) {
		if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
				|| address.isSiteLocalAddress() || address.isMulticastAddress()) {
			return true;
		}
		byte[] b = address.getAddress();
		if (address instanceof Inet4Address) {
			return isInternalIpv4(b);
		}
		if (address instanceof Inet6Address) {
			// IPv4 embutido: mapeado (::ffff:a.b.c.d, que o Java normalmente já converte), compatível (::a.b.c.d) e
			// NAT64 (64:ff9b::/96).
			if (isZero(b, 0, 10) && ((b[10] == (byte) 0xff && b[11] == (byte) 0xff) || (b[10] == 0 && b[11] == 0))) {
				return isInternalIpv4(new byte[] { b[12], b[13], b[14], b[15] });
			}
			if (b[0] == 0x00 && b[1] == 0x64 && b[2] == (byte) 0xff && b[3] == (byte) 0x9b && isZero(b, 4, 12)) {
				return isInternalIpv4(new byte[] { b[12], b[13], b[14], b[15] });
			}
			// fc00::/7 (únicos locais, inclusive fd00:ec2::254 da AWS) e fec0::/10 (site-local antigo).
			return (b[0] & 0xfe) == 0xfc || ((b[0] & 0xff) == 0xfe && (b[1] & 0xc0) == 0xc0);
		}
		return true;
	}

	private static boolean isInternalIpv4(byte[] b) {
		int first = b[0] & 0xff;
		int second = b[1] & 0xff;
		return first == 0 // 0.0.0.0/8
				|| first == 10 // privada
				|| first == 127 // loopback
				|| (first == 100 && second >= 64 && second <= 127) // CGNAT 100.64/10
				|| (first == 169 && second == 254) // link-local e metadados de nuvem (169.254.169.254)
				|| (first == 172 && second >= 16 && second <= 31) // privada
				|| (first == 192 && second == 168) // privada
				|| (first == 192 && second == 0 && (b[2] & 0xff) == 0) // 192.0.0.0/24, reservada
				|| (first == 198 && (second == 18 || second == 19)) // 198.18.0.0/15, testes de rede
				|| first >= 224; // multicast, reservada e broadcast
	}

	private static boolean isZero(byte[] b, int from, int to) {
		for (int i = from; i < to; i++) {
			if (b[i] != 0) {
				return false;
			}
		}
		return true;
	}

	private static URI parse(String url) {
		if (url == null || url.isBlank() || url.length() > 2048) {
			return null;
		}
		try {
			return new URI(url.strip());
		}
		catch (URISyntaxException ex) {
			return null;
		}
	}

}
