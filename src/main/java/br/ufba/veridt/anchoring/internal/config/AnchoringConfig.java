package br.ufba.veridt.anchoring.internal.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

import org.bouncycastle.cert.X509CertificateHolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import br.ufba.veridt.anchoring.internal.config.AnchoringProperties.SignerProvider;
import br.ufba.veridt.anchoring.internal.config.AnchoringProperties.TsaProvider;
import br.ufba.veridt.anchoring.internal.crypto.Pem;
import br.ufba.veridt.anchoring.internal.signer.EphemeralSigner;
import br.ufba.veridt.anchoring.internal.signer.LocalKeySigner;
import br.ufba.veridt.anchoring.internal.signer.RemoteSigner;
import br.ufba.veridt.anchoring.internal.signer.VeridtSigner;
import br.ufba.veridt.anchoring.internal.tsa.LocalTimestampAuthority;
import br.ufba.veridt.anchoring.internal.tsa.Rfc3161TimestampAuthority;
import br.ufba.veridt.anchoring.internal.tsa.TimestampAuthority;
import br.ufba.veridt.shared.tenancy.TenancyProperties;
import tools.jackson.databind.json.JsonMapper;

/**
 * Configuração da ancoragem. Combinações perigosas impedem a subida (IMP-01, ADR-0005, P17): no modo dedicado, quem
 * opera o servidor é a TI do cliente, então não pode haver chave da Veridt na instalação nem autoridade ou assinatura
 * falsa, e a instalação precisa do seu certificado.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ AnchoringProperties.class, TenancyProperties.class })
public class AnchoringConfig {

	private static final Logger log = LoggerFactory.getLogger(AnchoringConfig.class);

	AnchoringConfig(AnchoringProperties anchoring, TenancyProperties tenancy) {
		AnchoringProperties.Signer signer = anchoring.signer();
		AnchoringProperties.Tsa tsa = anchoring.tsa();
		if (tsa.provider() == TsaProvider.RFC3161 && tsa.url() == null) {
			throw new IllegalStateException("veridt.anchoring.tsa.url é obrigatório com o provedor RFC3161");
		}
		if (signer.provider() == SignerProvider.REMOTE && (signer.url() == null || isBlank(signer.token()))) {
			throw new IllegalStateException(
					"veridt.anchoring.signer.url e veridt.anchoring.signer.token são obrigatórios com o provedor REMOTE");
		}
		if (signer.provider() == SignerProvider.LOCAL_KEY
				&& (signer.keystorePath() == null || signer.keystorePassword() == null)) {
			throw new IllegalStateException("veridt.anchoring.signer.keystore-path e keystore-password são obrigatórios"
					+ " com o provedor LOCAL_KEY");
		}
		if (!tenancy.dedicated()) {
			if (tsa.provider() == TsaProvider.FAKE || signer.provider() == SignerProvider.FAKE) {
				log.warn("Ancoragem com implementação falsa: as evidências desta instalação não têm prova externa");
			}
			return;
		}
		if (tsa.provider() == TsaProvider.FAKE) {
			throw new IllegalStateException("veridt.anchoring.tsa.provider=fake não pode ser usado no modo dedicado");
		}
		if (signer.provider() != SignerProvider.REMOTE) {
			throw new IllegalStateException("No modo dedicado veridt.anchoring.signer.provider precisa ser remote: a "
					+ "chave da Veridt não pode ficar numa instalação operada pelo cliente (ADR-0005)");
		}
		if (anchoring.installationCertificate() == null) {
			throw new IllegalStateException(
					"veridt.anchoring.installation-certificate é obrigatório no modo dedicado (ADR-0005, item 6)");
		}
	}

	@Bean
	InstallationIdentity installationIdentity(AnchoringProperties properties, ObjectProvider<BuildProperties> build) {
		BuildProperties info = build.getIfAvailable();
		String version = info == null ? "desconhecida" : info.getVersion();
		return new InstallationIdentity(properties.installationId(), certificateSha256(properties), version);
	}

	@Bean
	TimestampAuthority timestampAuthority(AnchoringProperties properties) {
		AnchoringProperties.Tsa tsa = properties.tsa();
		return switch (tsa.provider()) {
			case FAKE -> new LocalTimestampAuthority();
			case RFC3161 -> new Rfc3161TimestampAuthority(tsa.url(), tsa.timeout(), trusted(tsa.trustedCertificate()));
		};
	}

	@Bean
	VeridtSigner veridtSigner(AnchoringProperties properties, InstallationIdentity installation, JsonMapper json) {
		AnchoringProperties.Signer signer = properties.signer();
		return switch (signer.provider()) {
			case FAKE -> new EphemeralSigner();
			case LOCAL_KEY -> new LocalKeySigner(signer.keystorePath(), signer.keystorePassword().toCharArray());
			case REMOTE -> new RemoteSigner(signer.url(), signer.token(), signer.timeout(),
					installation.softwareVersion(), installation.id(), json);
		};
	}

	private static X509CertificateHolder trusted(Path path) {
		if (path == null) {
			return null;
		}
		List<X509CertificateHolder> certificates = Pem.read(readText(path));
		if (certificates.isEmpty()) {
			throw new IllegalStateException("veridt.anchoring.tsa.trusted-certificate não tem certificado");
		}
		return certificates.getFirst();
	}

	private static String certificateSha256(AnchoringProperties properties) {
		Path path = properties.installationCertificate();
		if (path == null) {
			return null;
		}
		String pem = readText(path);
		if (Pem.read(pem).isEmpty()) {
			throw new IllegalStateException("veridt.anchoring.installation-certificate não tem certificado");
		}
		try {
			return HexFormat.of()
				.formatHex(MessageDigest.getInstance("SHA-256").digest(pem.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static String readText(Path path) {
		try {
			return Files.readString(path, StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Não foi possível ler " + path.getFileName(), ex);
		}
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}

}
