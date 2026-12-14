package br.ufba.veridt.capture.internal.config;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Captura de conteúdo ({@code veridt.capture.*}). Os custos seguem a P4: a tela custa {@code screenshotCredits},
 * debitados ao iniciar; o vídeo custa {@code videoBlockCredits} no início de cada bloco de {@code blockDuration},
 * gravado em partes de {@code partDuration}. O bloco precisa ser múltiplo da parte, para o débito cair sempre no início
 * de uma parte.
 *
 * @param engine motor de captura: {@code PLAYWRIGHT} (navegador real) ou {@code FAKE} (testes; recusado no modo
 *        dedicado)
 * @param allowPrivateNetworks libera endereços internos no bloqueio de SSRF; só para testes com servidor local, recusado
 *        no modo dedicado
 * @param allowedOrigins origens aceitas no WebSocket da captura ao vivo (a autenticação é por cookie)
 * @param warmUp prepara o driver do Playwright na subida, em segundo plano: a primeira extração leva até 1,5 min
 *        (SPK-01), e sem isso quem paga é a primeira captura. Ligado na imagem Docker; desligado nos testes
 */
@Validated
@ConfigurationProperties("veridt.capture")
public record CaptureProperties(@DefaultValue("PLAYWRIGHT") @NotNull Engine engine,
		@DefaultValue("1") @Min(1) int screenshotCredits, @DefaultValue("2") @Min(1) int videoBlockCredits,
		@DefaultValue("5m") @NotNull Duration blockDuration, @DefaultValue("30s") @NotNull Duration partDuration,
		@DefaultValue("1h") @NotNull Duration maxDuration, @DefaultValue("30s") @NotNull Duration pageLoadTimeout,
		@DefaultValue("2") @Min(1) @Max(50) int maxConcurrent, @DefaultValue("5") @Min(1) @Max(30) int frameRate,
		@DefaultValue("1280") @Min(320) int viewportWidth, @DefaultValue("720") @Min(240) int viewportHeight,
		@DefaultValue("false") boolean allowPrivateNetworks,
		@DefaultValue("http://localhost:3000") List<String> allowedOrigins, @DefaultValue("false") boolean warmUp) {

	public enum Engine {
		PLAYWRIGHT,
		FAKE
	}

	public CaptureProperties {
		if (partDuration.isNegative() || partDuration.isZero() || blockDuration.toMillis() % partDuration.toMillis() != 0
				|| blockDuration.compareTo(partDuration) < 0) {
			throw new IllegalArgumentException(
					"veridt.capture.block-duration precisa ser um múltiplo positivo de veridt.capture.part-duration");
		}
	}

	/** Quantas partes formam um bloco cobrado. */
	public int partsPerBlock() {
		return (int) (blockDuration.toMillis() / partDuration.toMillis());
	}

	/** Bloco (a partir de 1) a que pertence a parte (a partir de 1). */
	public int blockOfPart(int part) {
		return (part - 1) / partsPerBlock() + 1;
	}

}
