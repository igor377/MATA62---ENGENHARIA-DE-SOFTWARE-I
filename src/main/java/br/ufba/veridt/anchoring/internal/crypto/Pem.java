package br.ufba.veridt.anchoring.internal.crypto;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.openssl.PEMParser;
import org.bouncycastle.openssl.jcajce.JcaPEMWriter;

/** Certificados em PEM: é assim que eles vão para o banco e para o ZIP, legíveis pelo {@code openssl}. */
public final class Pem {

	private Pem() {
	}

	public static String write(Collection<X509CertificateHolder> certificates) {
		StringWriter text = new StringWriter();
		try (JcaPEMWriter writer = new JcaPEMWriter(text)) {
			for (X509CertificateHolder certificate : certificates) {
				writer.writeObject(certificate);
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return text.toString();
	}

	public static List<X509CertificateHolder> read(String pem) {
		List<X509CertificateHolder> certificates = new ArrayList<>();
		try (PEMParser parser = new PEMParser(new StringReader(pem))) {
			Object item;
			while ((item = parser.readObject()) != null) {
				if (item instanceof X509CertificateHolder certificate) {
					certificates.add(certificate);
				}
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return certificates;
	}

}
