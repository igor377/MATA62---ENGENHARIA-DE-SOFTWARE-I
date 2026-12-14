package br.ufba.veridt.shared.tenancy;

import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import br.ufba.veridt.shared.validation.CpfValidator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Modo da instalação e, no modo dedicado, a organização e o primeiro administrador criados na subida (TEN-09). Cada
 * módulo que lê estas propriedades as habilita na própria configuração.
 *
 * @param mode {@code SHARED} (padrão) ou {@code DEDICATED}
 * @param installation obrigatório no modo dedicado; ignorado no compartilhado
 */
@Validated
@ConfigurationProperties("veridt.tenancy")
public record TenancyProperties(@DefaultValue("SHARED") @NotNull TenancyMode mode,
		@DefaultValue @Valid @NotNull Installation installation) {

	public boolean dedicated() {
		return mode == TenancyMode.DEDICATED;
	}

	/**
	 * IMP-01: o modo dedicado não sobe sem saber qual organização e qual administrador criar. No compartilhado os
	 * campos vêm vazios das variáveis de ambiente e são ignorados.
	 */
	@AssertTrue(message = "o modo dedicado exige veridt.tenancy.installation.* completo e válido: organization-id, "
			+ "organization-type (ESCRITORIO ou INSTITUICAO_PUBLICA), organization-name, admin-name, admin-email e admin-cpf")
	public boolean isInstallationValid() {
		return !dedicated() || installation.valid();
	}

	/**
	 * @param organizationId ID fixo da organização da instalação, o mesmo em toda subida
	 * @param organizationType {@code ESCRITORIO} ou {@code INSTITUICAO_PUBLICA}
	 * @param organizationName nome exibido da organização
	 * @param adminName nome do primeiro administrador
	 * @param adminEmail e-mail do primeiro administrador, que recebe o link para definir a senha
	 * @param adminCpf CPF do primeiro administrador
	 */
	public record Installation(UUID organizationId, String organizationType, @Size(max = 150) String organizationName,
			@Size(max = 150) String adminName, @Size(max = 254) String adminEmail, String adminCpf) {

		private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

		boolean valid() {
			return organizationId != null && present(organizationName) && present(adminName)
					&& ("ESCRITORIO".equals(organizationType) || "INSTITUICAO_PUBLICA".equals(organizationType))
					&& adminEmail != null && EMAIL.matcher(adminEmail.strip()).matches()
					&& adminCpf != null && CpfValidator.isValid(adminCpf);
		}

		private static boolean present(String value) {
			return value != null && !value.isBlank();
		}

	}

}
