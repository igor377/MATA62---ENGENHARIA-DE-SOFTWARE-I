package br.ufba.veridt.shared.tenancy;

import static br.ufba.veridt.shared.tenancy.Permission.COMPRAR_CREDITOS;
import static br.ufba.veridt.shared.tenancy.Permission.CONSULTAR_CREDITOS;
import static br.ufba.veridt.shared.tenancy.Permission.CONSULTAR_REGISTROS;
import static br.ufba.veridt.shared.tenancy.Permission.CRIAR_REGISTROS;
import static br.ufba.veridt.shared.tenancy.Permission.EXPORTAR_REGISTROS;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;

import org.junit.jupiter.api.Test;

/** Matriz de papéis e permissões proposta na P13. */
class RolePermissionsTests {

	@Test
	void administradorPodeTudo() {
		assertThat(Role.ADMINISTRADOR.permissions()).isEqualTo(EnumSet.allOf(Permission.class));
	}

	@Test
	void registradorCapturaConsultaEExportaMasNaoCompraNemGere() {
		assertThat(Role.REGISTRADOR.permissions()).containsExactlyInAnyOrder(CRIAR_REGISTROS, CONSULTAR_REGISTROS,
				EXPORTAR_REGISTROS, CONSULTAR_CREDITOS);
	}

	@Test
	void consultaSoConsultaEExporta() {
		assertThat(Role.CONSULTA.permissions()).containsExactlyInAnyOrder(CONSULTAR_REGISTROS, EXPORTAR_REGISTROS,
				CONSULTAR_CREDITOS);
		assertThat(Role.CONSULTA.allows(COMPRAR_CREDITOS)).isFalse();
		assertThat(Role.CONSULTA.allows(CRIAR_REGISTROS)).isFalse();
	}

}
