package br.ufba.veridt.anchoring.internal.signer;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.bouncycastle.cert.X509CertificateHolder;

/**
 * Chave da Veridt num PKCS#12 (P17). Só existe no modo compartilhado, que é a infraestrutura da própria Veridt; no
 * modo dedicado quem opera o servidor teria a chave, o que a ADR-0005 proíbe. Usa a primeira entrada com chave privada.
 */
public class LocalKeySigner extends CmsSigner {

	public LocalKeySigner(Path keystore, char[] password) {
		this(load(keystore, password));
	}

	private LocalKeySigner(Entry entry) {
		super(entry.key(), entry.chain());
	}

	private record Entry(PrivateKey key, List<X509CertificateHolder> chain) {
	}

	private static Entry load(Path path, char[] password) {
		try (InputStream input = Files.newInputStream(path)) {
			KeyStore keystore = KeyStore.getInstance("PKCS12");
			keystore.load(input, password);
			for (String alias : Collections.list(keystore.aliases())) {
				if (keystore.isKeyEntry(alias)) {
					List<X509CertificateHolder> chain = new ArrayList<>();
					for (Certificate certificate : keystore.getCertificateChain(alias)) {
						chain.add(new X509CertificateHolder(certificate.getEncoded()));
					}
					return new Entry((PrivateKey) keystore.getKey(alias, password), chain);
				}
			}
			throw new IllegalStateException("O PKCS#12 da assinatura não tem chave privada");
		}
		catch (IOException | GeneralSecurityException ex) {
			throw new IllegalStateException("Não foi possível abrir o PKCS#12 da assinatura", ex);
		}
	}

}
