package br.ufba.veridt.shared.tenancy;

import java.util.EnumSet;
import java.util.Set;

/**
 * Papel do membro na organização e o que ele permite. A lista segue a proposta da P13, ainda pendente com o cliente: o
 * mecanismo da ADR-0003 não depende dela, e mudar um papel é mudar só este enum e o CHECK de
 * {@code membro_organizacao.papel}.
 */
public enum Role {

	ADMINISTRADOR(EnumSet.allOf(Permission.class)),
	REGISTRADOR(EnumSet.of(Permission.CRIAR_REGISTROS, Permission.CONSULTAR_REGISTROS, Permission.EXPORTAR_REGISTROS,
			Permission.CONSULTAR_CREDITOS)),
	CONSULTA(EnumSet.of(Permission.CONSULTAR_REGISTROS, Permission.EXPORTAR_REGISTROS, Permission.CONSULTAR_CREDITOS));

	private final Set<Permission> permissions;

	Role(Set<Permission> permissions) {
		this.permissions = Set.copyOf(permissions);
	}

	public boolean allows(Permission permission) {
		return permissions.contains(permission);
	}

	public Set<Permission> permissions() {
		return permissions;
	}

}
