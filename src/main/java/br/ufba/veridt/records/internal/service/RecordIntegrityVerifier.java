package br.ufba.veridt.records.internal.service;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.security.DigestInputStream;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import br.ufba.veridt.records.internal.domain.ContentRecordFile;
import br.ufba.veridt.storage.FileStorage;
import br.ufba.veridt.storage.StoredFile;
import br.ufba.veridt.storage.StoredFileNotFoundException;

/**
 * Verificação de integridade (REC-06): relê cada arquivo do storage por stream, recalcula o SHA-256 e compara com o
 * hash gravado no registro e com os metadados do storage. Usada antes do ZIP e, depois, do relatório.
 */
@Component
public class RecordIntegrityVerifier {

	private final FileStorage storage;

	public RecordIntegrityVerifier(FileStorage storage) {
		this.storage = storage;
	}

	/** O primeiro arquivo com problema, ou vazio se todos conferem. */
	public Optional<Issue> verify(List<ContentRecordFile> files) {
		for (ContentRecordFile file : files) {
			Optional<Issue> issue = verify(file);
			if (issue.isPresent()) {
				return issue;
			}
		}
		return Optional.empty();
	}

	private Optional<Issue> verify(ContentRecordFile file) {
		Optional<StoredFile> stored = storage.find(file.getStorageKey());
		if (stored.isEmpty()) {
			return Optional.of(new Issue(file.getPosition(), Issue.MISSING));
		}
		if (stored.get().size() != file.getSizeBytes() || !stored.get().sha256().equals(file.getSha256())) {
			return Optional.of(new Issue(file.getPosition(), Issue.MISMATCH));
		}
		try (DigestInputStream input = new DigestInputStream(storage.open(file.getStorageKey()), Sha256.newDigest())) {
			long size = input.transferTo(OutputStream.nullOutputStream());
			if (size != file.getSizeBytes() || !Sha256.hex(input.getMessageDigest()).equals(file.getSha256())) {
				return Optional.of(new Issue(file.getPosition(), Issue.MISMATCH));
			}
			return Optional.empty();
		}
		catch (StoredFileNotFoundException ex) {
			return Optional.of(new Issue(file.getPosition(), Issue.MISSING));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/** Arquivo com problema: a posição no registro e o motivo, gravados no detalhe da auditoria. */
	public record Issue(int position, String reason) {

		static final String MISSING = "ARQUIVO_AUSENTE";

		static final String MISMATCH = "ARQUIVO_DIVERGENTE";

		public String detail() {
			return reason + ":" + position;
		}

	}

}
