package br.ufba.veridt.shared.tenancy;

/**
 * Modo da instalação (ADR-0004, ADR-0006). O mesmo artefato roda nos dois; a diferença está só na configuração.
 */
public enum TenancyMode {

	/** Várias organizações no mesmo banco, separadas pela aplicação e pelo Row-Level Security. */
	SHARED("COMPARTILHADO"),

	/** Uma única organização, criada na subida; o cadastro é só por convite (P21). */
	DEDICATED("DEDICADO");

	private final String databaseValue;

	TenancyMode(String databaseValue) {
		this.databaseValue = databaseValue;
	}

	/** Valor gravado na tabela {@code instalacao}. */
	public String databaseValue() {
		return databaseValue;
	}

}
