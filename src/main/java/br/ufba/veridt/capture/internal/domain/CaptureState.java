package br.ufba.veridt.capture.internal.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * Máquina de estados da sessão de captura (CAP-01). O banco repete a regra num trigger (V18).
 *
 * <pre>
 * INICIANDO -> EM_ANDAMENTO -> CONCLUIDA | INTERROMPIDA | FALHOU
 * INICIANDO -> CONCLUIDA | INTERROMPIDA | FALHOU
 * </pre>
 */
public enum CaptureState {

	/** Créditos debitados e registro criado; o navegador ainda abre a página. */
	INICIANDO,
	/** Página aberta; gravando ou tirando a imagem. */
	EM_ANDAMENTO,
	/** Terminou normalmente; o registro foi concluído. */
	CONCLUIDA,
	/** Parou no meio (queda do sistema ou do navegador); o registro foi interrompido com o que já tinha. */
	INTERROMPIDA,
	/** Não chegou a produzir nada útil; o registro foi interrompido e o crédito, estornado. */
	FALHOU;

	public boolean isFinal() {
		return this == CONCLUIDA || this == INTERROMPIDA || this == FALHOU;
	}

	public boolean canMoveTo(CaptureState next) {
		return next != this && allowedNext().contains(next);
	}

	private Set<CaptureState> allowedNext() {
		return switch (this) {
			case INICIANDO -> EnumSet.of(EM_ANDAMENTO, CONCLUIDA, INTERROMPIDA, FALHOU);
			case EM_ANDAMENTO -> EnumSet.of(CONCLUIDA, INTERROMPIDA, FALHOU);
			case CONCLUIDA, INTERROMPIDA, FALHOU -> EnumSet.noneOf(CaptureState.class);
		};
	}

}
