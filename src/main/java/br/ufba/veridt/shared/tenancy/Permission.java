package br.ufba.veridt.shared.tenancy;

/**
 * Permissão exigida por uma operação (ADR-0003). Cada rota declara a sua com {@link RequiresPermission}; o que não for
 * declarado é negado.
 */
public enum Permission {

	CONSULTAR_REGISTROS,
	EXPORTAR_REGISTROS,
	CRIAR_REGISTROS,
	CONSULTAR_CREDITOS,
	COMPRAR_CREDITOS,
	GERIR_ORGANIZACAO

}
