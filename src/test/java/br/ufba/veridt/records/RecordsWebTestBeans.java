package br.ufba.veridt.records;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import br.ufba.veridt.anchoring.internal.exception.AnchoringUnavailableException;
import br.ufba.veridt.anchoring.internal.tsa.LocalTimestampAuthority;
import br.ufba.veridt.anchoring.internal.tsa.TimestampAuthority;
import br.ufba.veridt.anchoring.internal.tsa.TimestampResult;
import br.ufba.veridt.storage.FileStorage;
import br.ufba.veridt.storage.InMemoryFileStorage;
import br.ufba.veridt.storage.StoredFile;

/**
 * Beans das classes de teste que sobem a aplicação inteira com registros e ancoragem ({@code RecordsWebTests},
 * {@code ReportTests}, {@code AnchoringTests}): todas importam esta mesma configuração e dividem um contexto.
 */
@TestConfiguration(proxyBeanMethods = false)
public class RecordsWebTestBeans {

	@Bean
	@Primary
	public TamperableFileStorage tamperableFileStorage() {
		return new TamperableFileStorage();
	}

	@Bean
	@Primary
	public ControllableTimestampAuthority controllableTimestampAuthority() {
		return new ControllableTimestampAuthority();
	}

	/** Storage em memória em que o teste troca o conteúdo de um arquivo, como faria quem mexesse no bucket. */
	public static class TamperableFileStorage implements FileStorage {

		private final InMemoryFileStorage delegate = new InMemoryFileStorage();

		private final Set<String> tampered = ConcurrentHashMap.newKeySet();

		public void adulterar(String key) {
			tampered.add(key);
		}

		@Override
		public StoredFile store(String key, InputStream content) {
			return delegate.store(key, content);
		}

		@Override
		public InputStream open(String key) {
			if (tampered.contains(key)) {
				delegate.open(key);
				return new ByteArrayInputStream("conteúdo adulterado".getBytes(StandardCharsets.UTF_8));
			}
			return delegate.open(key);
		}

		@Override
		public Optional<StoredFile> find(String key) {
			return delegate.find(key);
		}

	}

	/** Autoridade de carimbo em memória que o teste tira do ar, como uma instalação sem rede. */
	public static class ControllableTimestampAuthority implements TimestampAuthority {

		private final LocalTimestampAuthority delegate = new LocalTimestampAuthority();

		private volatile boolean offline;

		public void foraDoAr(boolean offline) {
			this.offline = offline;
		}

		@Override
		public TimestampResult timestamp(byte[] sha256) {
			if (offline) {
				throw new AnchoringUnavailableException("TSA_INDISPONIVEL");
			}
			return delegate.timestamp(sha256);
		}

	}

}
