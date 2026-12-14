package br.ufba.veridt.records;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Dados para iniciar um registro (Apêndice A: endereço do site e título). O nome e o CPF do responsável são cópias do
 * momento da captura: records não consulta identity (P5). O CPF é opcional só para quem chama sem ele (registros de
 * teste); a captura sempre o envia. O bloqueio de endereços internos (SSRF) é de quem captura, não daqui.
 */
public record NewRecord(@NotBlank @Size(max = 150) String title,
		@NotBlank @Size(max = 2048) @Pattern(regexp = "https?://\\S+") String url,
		@NotBlank @Size(max = 150) String responsibleName, @Pattern(regexp = "[0-9]{11}") String responsibleCpf) {

	public NewRecord(String title, String url, String responsibleName) {
		this(title, url, responsibleName, null);
	}

	/** Sem o nome e o CPF do responsável, que são dados pessoais. */
	@Override
	public String toString() {
		return "NewRecord[title=" + title + "]";
	}

}
