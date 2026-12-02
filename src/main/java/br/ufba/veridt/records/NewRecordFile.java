package br.ufba.veridt.records;

import java.time.Instant;

import br.ufba.veridt.storage.StoredFile;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Arquivo já gravado no {@code storage} para anexar ao registro.
 *
 * @param stored o que o {@code FileStorage.store} devolveu; é conferido de novo no storage antes de anexar
 * @param contentType tipo MIME, que define a extensão do nome gerado
 * @param pageUrl página aberta no momento da captura ("site da imagem")
 */
public record NewRecordFile(@NotNull RecordFileKind kind, @NotNull StoredFile stored,
		@NotBlank @Size(max = 100) @Pattern(regexp = "[a-z]+/[a-z0-9.+-]+") String contentType,
		@NotBlank @Size(max = 2048) @Pattern(regexp = "https?://\\S+") String pageUrl, @NotNull Instant capturedAt) {
}
