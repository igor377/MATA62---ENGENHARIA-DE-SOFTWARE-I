package br.ufba.veridt.capture.internal.dto;

import java.time.Instant;
import java.util.UUID;

import br.ufba.veridt.capture.internal.domain.CaptureState;
import br.ufba.veridt.capture.internal.domain.CaptureType;

/**
 * Estado da captura. O registro ({@code recordId}) já existe desde o início: as partes salvas aparecem nele mesmo se a
 * captura for interrompida.
 *
 * @param reason código do fim ({@code PARADA_PELO_USUARIO}, {@code SALDO_ESGOTADO}, {@code DURACAO_MAXIMA},
 *        {@code PAGINA_NAO_ABRIU}, {@code FALHA_DO_MOTOR}, {@code REINICIO_DO_SISTEMA}...), nulo enquanto roda
 */
public record CaptureResponse(UUID id, UUID recordId, CaptureType type, CaptureState state, String url, int parts,
		int creditsDebited, int creditsRefunded, String reason, Instant startedAt, Instant finishedAt) {
}
