package br.ufba.veridt.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import br.ufba.veridt.capture.internal.config.CaptureProperties;
import br.ufba.veridt.capture.internal.exception.UrlNotAllowedException;
import br.ufba.veridt.capture.internal.security.UrlGuard;

/** Bloqueio de SSRF (CAP-02) com um resolvedor de nomes falso: nenhuma consulta de DNS de verdade. */
class UrlGuardTests {

	private static final Map<String, String[]> DNS = Map.of("exemplo.com.br", new String[] { "93.184.216.34" },
			"interno.exemplo", new String[] { "10.0.0.5" }, "misto.exemplo",
			new String[] { "93.184.216.34", "127.0.0.1" }, "metadados.exemplo", new String[] { "169.254.169.254" },
			"v6.exemplo", new String[] { "2606:2800:220:1:248:1893:25c8:1946" });

	private final UrlGuard guard = new UrlGuard(UrlGuardTests::resolve, properties(false));

	@Test
	void enderecoPublicoPassa() {
		assertThat(guard.check("https://exemplo.com.br/pagina?x=1")).hasHost("exemplo.com.br");
		assertThat(guard.isAllowed("http://v6.exemplo/")).isTrue();
		assertThat(guard.isAllowed("https://93.184.216.34/")).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "ftp://exemplo.com.br/", "file:///etc/passwd", "javascript:alert(1)",
			"data:text/html,oi", "exemplo.com.br", "https://", "http:///caminho", "" })
	void soHttpComHost(String url) {
		assertThat(guard.isAllowed(url)).isFalse();
		assertThatThrownBy(() -> guard.check(url)).isInstanceOf(UrlNotAllowedException.class);
	}

	@ParameterizedTest
	@ValueSource(strings = { "http://127.0.0.1/", "http://localhost/", "http://0.0.0.0/", "http://10.1.2.3/",
			"http://172.16.0.1/", "http://172.31.255.255/", "http://192.168.0.10/", "http://100.64.0.1/",
			"http://169.254.169.254/latest/meta-data/", "http://192.0.0.1/", "http://198.18.0.1/",
			"http://224.0.0.1/", "http://255.255.255.255/", "http://[::1]/", "http://[::]/", "http://[fe80::1]/",
			"http://[fd00:ec2::254]/", "http://[fc00::1]/", "http://[::ffff:127.0.0.1]/", "http://[::ffff:a9fe:a9fe]/",
			"http://[64:ff9b::a00:1]/", "http://2130706433/", "http://0x7f000001/", "http://0177.0.0.1/", "http://127.1/", "http://usuario@127.0.0.1/" })
	void enderecoInternoEhRecusado(String url) {
		assertThat(guard.isAllowed(url)).as(url).isFalse();
	}

	@Test
	void nomeQueResolveParaInternoEhRecusado() {
		assertThat(guard.isAllowed("https://interno.exemplo/")).isFalse();
		assertThat(guard.isAllowed("https://metadados.exemplo/")).isFalse();
		// Basta um endereço interno entre os resolvidos.
		assertThat(guard.isAllowed("https://misto.exemplo/")).isFalse();
		assertThat(guard.isAllowed("https://nao-existe.exemplo/")).isFalse();
	}

	@Test
	void faixasVizinhasDasPrivadasSaoPublicas() {
		assertThat(guard.isAllowed("http://172.32.0.1/")).isTrue();
		assertThat(guard.isAllowed("http://100.128.0.1/")).isTrue();
		assertThat(guard.isAllowed("http://192.169.0.1/")).isTrue();
		assertThat(guard.isAllowed("http://11.0.0.1/")).isTrue();
	}

	@Test
	void redesPrivadasLiberadasSoPorPropriedade() {
		UrlGuard liberado = new UrlGuard(UrlGuardTests::resolve, properties(true));

		assertThat(liberado.isAllowed("http://127.0.0.1:8080/")).isTrue();
		assertThat(liberado.isAllowed("file:///etc/passwd")).isFalse();
	}

	private static InetAddress[] resolve(String host) throws UnknownHostException {
		String[] addresses = DNS.get(host);
		if (addresses == null) {
			// Literais (IPv4, IPv6, decimal) não consultam DNS; "localhost" vem do sistema.
			if (host.matches("[0-9a-fA-Fx.:\\[\\]]+") || host.equals("localhost")) {
				return InetAddress.getAllByName(host);
			}
			throw new UnknownHostException(host);
		}
		InetAddress[] result = new InetAddress[addresses.length];
		for (int i = 0; i < addresses.length; i++) {
			result[i] = InetAddress.getByName(addresses[i]);
		}
		return result;
	}

	private static CaptureProperties properties(boolean allowPrivateNetworks) {
		return new CaptureProperties(CaptureProperties.Engine.FAKE, 1, 2, Duration.ofMinutes(5),
				Duration.ofSeconds(30), Duration.ofHours(1), Duration.ofSeconds(30), 2, 5, 1280, 720,
				allowPrivateNetworks, List.of("http://localhost:3000"), false);
	}

}
