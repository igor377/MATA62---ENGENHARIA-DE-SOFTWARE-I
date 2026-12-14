package br.ufba.veridt.anchoring.internal.config;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Ancoragem externa das evidências e da cadeia de auditoria (ADR-0005).
 *
 * @param installationId identificação desta instalação, emitida pela Veridt e gravada em todo manifesto
 * @param installationCertificate certificado da instalação emitido pela Veridt (PEM, item 6 da ADR-0005); o manifesto
 *        leva o SHA-256 dele. Opcional fora do modo dedicado
 * @param retryInterval de quanto em quanto tempo as ancoragens pendentes são tentadas de novo
 * @param maxBackoff maior espera entre duas tentativas da mesma ancoragem
 * @param auditInterval de quanto em quanto tempo a cabeça de cada cadeia de auditoria é carimbada (ANC-04)
 * @param batchSize quantas pendentes de uma organização são tentadas por rodada
 */
@Validated
@ConfigurationProperties("veridt.anchoring")
public record AnchoringProperties(@DefaultValue("veridt-dev") @NotBlank String installationId,
		Path installationCertificate, @DefaultValue("PT1M") @NotNull Duration retryInterval,
		@DefaultValue("PT1H") @NotNull Duration maxBackoff, @DefaultValue("PT24H") @NotNull Duration auditInterval,
		@DefaultValue("20") @Min(1) int batchSize, @DefaultValue @Valid Tsa tsa, @DefaultValue @Valid Signer signer) {

	/**
	 * Autoridade de carimbo do tempo (ANC-01, P18).
	 *
	 * @param provider {@code FAKE}: autoridade em memória, só para testes e desenvolvimento; {@code RFC3161}: uma TSA
	 *        de verdade (gratuita em desenvolvimento, credenciada na ICP-Brasil em produção)
	 * @param url endereço da TSA ({@code application/timestamp-query})
	 * @param trustedCertificate certificado (PEM) em que a TSA precisa estar encadeada; vazio aceita o certificado
	 *        que vem no próprio carimbo
	 */
	public record Tsa(@DefaultValue("FAKE") @NotNull TsaProvider provider, URI url, Path trustedCertificate,
			@DefaultValue("PT30S") @NotNull Duration timeout) {
	}

	/**
	 * Assinatura da Veridt (ANC-02, P17).
	 *
	 * @param provider {@code FAKE}: chave gerada na subida, só para testes e desenvolvimento; {@code LOCAL_KEY}: chave
	 *        da Veridt em PKCS#12, só no modo compartilhado; {@code REMOTE}: serviço de assinatura da Veridt
	 * @param keystorePath arquivo PKCS#12 da chave local
	 * @param keystorePassword senha do PKCS#12 (variável de ambiente, nunca no repositório)
	 * @param url endereço do serviço de assinatura remoto
	 * @param token credencial desta instalação no serviço de assinatura
	 */
	public record Signer(@DefaultValue("FAKE") @NotNull SignerProvider provider, Path keystorePath,
			String keystorePassword, URI url, String token, @DefaultValue("PT30S") @NotNull Duration timeout) {

		@Override
		public String toString() {
			return "Signer[provider=" + provider + ", url=" + url + "]";
		}

	}

	public enum TsaProvider {
		FAKE,
		RFC3161
	}

	public enum SignerProvider {
		FAKE,
		LOCAL_KEY,
		REMOTE
	}

}
