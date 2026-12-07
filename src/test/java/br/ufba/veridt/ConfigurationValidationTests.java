package br.ufba.veridt;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import br.ufba.veridt.anchoring.internal.config.AnchoringConfig;
import br.ufba.veridt.anchoring.internal.crypto.Pem;
import br.ufba.veridt.anchoring.internal.crypto.SelfSigned;
import tools.jackson.databind.json.JsonMapper;
import br.ufba.veridt.capture.internal.config.CaptureConfig;
import br.ufba.veridt.capture.internal.engine.CaptureEngine;
import br.ufba.veridt.capture.internal.engine.FakeCaptureEngine;
import br.ufba.veridt.capture.internal.engine.PlaywrightCaptureEngine;
import br.ufba.veridt.credits.internal.config.CreditsConfig;
import br.ufba.veridt.shared.tenancy.TenancyMode;
import br.ufba.veridt.shared.tenancy.TenancyProperties;

/** IMP-01: combinações perigosas de configuração impedem a subida (ADR-0006). Sem banco. */
class ConfigurationValidationTests {

	private static final String[] INSTALACAO = { "veridt.tenancy.installation.organization-id=8f0e6f5c-2f1a-4c55-9a39-0d6f4b5d1e11",
			"veridt.tenancy.installation.organization-type=INSTITUICAO_PUBLICA",
			"veridt.tenancy.installation.organization-name=Defensoria",
			"veridt.tenancy.installation.admin-name=Ana Souza",
			"veridt.tenancy.installation.admin-email=admin@exemplo.com",
			"veridt.tenancy.installation.admin-cpf=52998224725" };

	private final ApplicationContextRunner creditos = new ApplicationContextRunner()
		.withUserConfiguration(CreditsConfig.class);

	private final ApplicationContextRunner captura = new ApplicationContextRunner()
		.withUserConfiguration(CaptureConfig.class);

	private final ApplicationContextRunner ancoragem = new ApplicationContextRunner()
		.withUserConfiguration(AnchoringConfig.class)
		.withBean(JsonMapper.class, () -> JsonMapper.builder().build());

	private final ApplicationContextRunner modo = new ApplicationContextRunner()
		.withUserConfiguration(SoModo.class);

	@Test
	void padraoSobe() {
		creditos.run(context -> assertThat(context).hasNotFailed());
		modo.run(context -> assertThat(context.getBean(TenancyProperties.class).mode()).isEqualTo(TenancyMode.SHARED));
	}

	@Test
	void simulacaoComProvedorRealNaoSobe() {
		creditos.withPropertyValues("veridt.payment.simulation-enabled=true", "veridt.payment.provider=mercado-pago")
			.run(context -> assertThat(context).hasFailed()
				.getFailure()
				.hasStackTraceContaining("veridt.payment.simulation-enabled"));
	}

	@Test
	void simulacaoNoModoDedicadoNaoSobe() {
		creditos.withPropertyValues("veridt.payment.simulation-enabled=true", "veridt.tenancy.mode=DEDICATED")
			.withPropertyValues(INSTALACAO)
			.run(context -> assertThat(context).hasFailed()
				.getFailure()
				.hasStackTraceContaining("modo dedicado"));
		creditos.withPropertyValues("veridt.payment.simulation-enabled=true")
			.run(context -> assertThat(context).hasNotFailed());
	}

	@Test
	void modoDedicadoSemOsDadosDaInstalacaoNaoSobe() {
		modo.withPropertyValues("veridt.tenancy.mode=DEDICATED")
			.run(context -> assertThat(context).hasFailed()
				.getFailure()
				.hasStackTraceContaining("veridt.tenancy.installation"));
		modo.withPropertyValues("veridt.tenancy.mode=DEDICATED")
			.withPropertyValues(INSTALACAO)
			.withPropertyValues("veridt.tenancy.installation.organization-type=PESSOAL")
			.run(context -> assertThat(context).hasFailed());
		modo.withPropertyValues("veridt.tenancy.mode=DEDICATED")
			.withPropertyValues(INSTALACAO)
			.run(context -> assertThat(context.getBean(TenancyProperties.class).dedicated()).isTrue());
	}

	@Test
	void motorDeCapturaEscolhidoPorPropriedade() {
		captura.run(context -> assertThat(context.getBean(CaptureEngine.class))
			.isInstanceOf(PlaywrightCaptureEngine.class));
		captura.withPropertyValues("veridt.capture.engine=FAKE")
			.run(context -> assertThat(context.getBean(CaptureEngine.class)).isInstanceOf(FakeCaptureEngine.class));
	}

	@Test
	void motorFalsoOuRedeInternaNoModoDedicadoNaoSobe() {
		captura.withPropertyValues("veridt.capture.engine=FAKE", "veridt.tenancy.mode=DEDICATED")
			.withPropertyValues(INSTALACAO)
			.run(context -> assertThat(context).hasFailed()
				.getFailure()
				.hasStackTraceContaining("veridt.capture.engine=fake"));
		captura.withPropertyValues("veridt.capture.allow-private-networks=true", "veridt.tenancy.mode=DEDICATED")
			.withPropertyValues(INSTALACAO)
			.run(context -> assertThat(context).hasFailed()
				.getFailure()
				.hasStackTraceContaining("veridt.capture.allow-private-networks"));
		captura.withPropertyValues("veridt.tenancy.mode=DEDICATED")
			.withPropertyValues(INSTALACAO)
			.run(context -> assertThat(context).hasNotFailed());
	}

	@Test
	void blocoQueNaoEMultiploDaParteNaoSobe() {
		captura.withPropertyValues("veridt.capture.block-duration=50s", "veridt.capture.part-duration=30s")
			.run(context -> assertThat(context).hasFailed()
				.getFailure()
				.hasStackTraceContaining("veridt.capture.block-duration"));
	}

	@Test
	void ancoragemFalsaOuChaveLocalNoModoDedicadoNaoSobe(@TempDir Path pasta) throws Exception {
		Path certificado = pasta.resolve("instalacao.pem");
		Files.writeString(certificado, Pem.write(List.of(
				SelfSigned.create("Instalação de teste", KeyPurposeId.id_kp_clientAuth).certificate())));
		String[] remoto = { "veridt.anchoring.tsa.provider=RFC3161", "veridt.anchoring.tsa.url=https://tsa.exemplo",
				"veridt.anchoring.signer.provider=REMOTE", "veridt.anchoring.signer.url=https://assinatura.exemplo",
				"veridt.anchoring.signer.token=credencial",
				"veridt.anchoring.installation-certificate=" + certificado.toString().replace('\\', '/') };

		ancoragem.run(context -> assertThat(context).hasNotFailed());
		ancoragem.withPropertyValues("veridt.tenancy.mode=DEDICATED")
			.withPropertyValues(INSTALACAO)
			.withPropertyValues(remoto)
			.withPropertyValues("veridt.anchoring.tsa.provider=FAKE")
			.run(context -> assertThat(context).hasFailed()
				.getFailure()
				.hasStackTraceContaining("veridt.anchoring.tsa.provider=fake"));
		ancoragem.withPropertyValues("veridt.tenancy.mode=DEDICATED")
			.withPropertyValues(INSTALACAO)
			.withPropertyValues(remoto)
			.withPropertyValues("veridt.anchoring.signer.provider=FAKE")
			.run(context -> assertThat(context).hasFailed()
				.getFailure()
				.hasStackTraceContaining("precisa ser remote"));
		ancoragem.withPropertyValues("veridt.tenancy.mode=DEDICATED")
			.withPropertyValues(INSTALACAO)
			.withPropertyValues(remoto)
			.withPropertyValues("veridt.anchoring.installation-certificate=")
			.run(context -> assertThat(context).hasFailed()
				.getFailure()
				.hasStackTraceContaining("veridt.anchoring.installation-certificate"));
		ancoragem.withPropertyValues("veridt.anchoring.signer.provider=REMOTE")
			.run(context -> assertThat(context).hasFailed()
				.getFailure()
				.hasStackTraceContaining("veridt.anchoring.signer.token"));
		ancoragem.withPropertyValues("veridt.tenancy.mode=DEDICATED")
			.withPropertyValues(INSTALACAO)
			.withPropertyValues(remoto)
			.run(context -> assertThat(context).hasNotFailed());
	}

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties(TenancyProperties.class)
	static class SoModo {

	}

}
