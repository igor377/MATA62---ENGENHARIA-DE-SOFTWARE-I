package br.ufba.veridt.records;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Dados para iniciar um registro (Apêndice A: endereço do site e título). O nome do responsável é uma cópia: records
 * não consulta identity (P5). O bloqueio de endereços internos (SSRF) é de quem captura, não daqui.
 */
public record NewRecord(@NotBlank @Size(max = 150) String title,
		@NotBlank @Size(max = 2048) @Pattern(regexp = "https?://\\S+") String url,
		@NotBlank @Size(max = 150) String responsibleName) {

	/** Sem o nome do responsável, que é dado pessoal. */
	@Override
	public String toString() {
		return "NewRecord[title=" + title + "]";
	}

}
