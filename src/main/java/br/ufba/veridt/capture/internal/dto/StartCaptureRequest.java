package br.ufba.veridt.capture.internal.dto;

import br.ufba.veridt.capture.internal.domain.CaptureType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Pedido de captura (CAP-02): tela ou gravação da navegação de uma página http/https. */
public record StartCaptureRequest(@NotNull CaptureType type, @NotBlank @Size(max = 150) String title,
		@NotBlank @Size(max = 2048) @Pattern(regexp = "https?://\\S+") String url) {
}
