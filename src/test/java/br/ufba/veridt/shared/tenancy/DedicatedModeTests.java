package br.ufba.veridt.shared.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import br.ufba.veridt.TestcontainersConfiguration;
import br.ufba.veridt.identity.internal.domain.UserType;
import br.ufba.veridt.identity.internal.dto.RegisterByInvitationRequest;
import br.ufba.veridt.identity.internal.dto.RegisterUserRequest;
import br.ufba.veridt.identity.internal.exception.RegistrationByInvitationOnlyException;
import br.ufba.veridt.identity.internal.service.RegistrationService;
import br.ufba.veridt.notification.internal.sender.EmailSender;
import br.ufba.veridt.organization.internal.exception.OrganizationCreationUnavailableException;
import br.ufba.veridt.organization.internal.service.OrganizationCreationService;

/**
 * Instalação dedicada (TEN-09, TEN-10, P21): a subida cria a única organização, aqui uma instituição pública, e o
 * primeiro administrador; não há cadastro aberto nem organização pessoal.
 */
@SpringBootTest(properties = { "veridt.tenancy.mode=DEDICATED",
		"veridt.tenancy.installation.organization-id=" + DedicatedModeTests.ORGANIZACAO,
		"veridt.tenancy.installation.organization-type=INSTITUICAO_PUBLICA",
		"veridt.tenancy.installation.organization-name=Defensoria Pública",
		"veridt.tenancy.installation.admin-name=Ana Souza",
		"veridt.tenancy.installation.admin-email=Admin@Exemplo.com",
		"veridt.tenancy.installation.admin-cpf=529.982.247-25" })
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import(TestcontainersConfiguration.class)
class DedicatedModeTests {

	static final String ORGANIZACAO = "6a1d8f7e-3b2c-4d5e-8f90-1a2b3c4d5e6f";

	@MockitoBean
	EmailSender emailSender;

	private final JdbcTemplate dono;
	private final ApplicationContext context;
	private final RegistrationService registration;
	private final OrganizationCreationService creation;

	DedicatedModeTests(@Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate dono, ApplicationContext context,
			RegistrationService registration, OrganizationCreationService creation) {
		this.dono = dono;
		this.context = context;
		this.registration = registration;
		this.creation = creation;
	}

	@Test
	void subidaCriaAOrganizacaoOAdministradorEOPedidoDeSenha() {
		UUID organizacao = UUID.fromString(ORGANIZACAO);

		assertThat(dono.queryForMap("SELECT tipo, nome FROM organizacao WHERE id = ?", organizacao))
			.containsEntry("tipo", "INSTITUICAO_PUBLICA")
			.containsEntry("nome", "Defensoria Pública");
		Map<String, Object> admin = dono.queryForMap(
				"SELECT id, cpf, tipo, email_confirmado_em IS NOT NULL AS confirmado FROM usuario WHERE email = ?",
				"admin@exemplo.com");
		assertThat(admin).containsEntry("cpf", "52998224725").containsEntry("tipo", "COMUM").containsEntry("confirmado", true);
		assertThat(dono.queryForList("SELECT papel FROM membro_organizacao WHERE organizacao_id = ? AND usuario_id = ?",
				String.class, organizacao, admin.get("id")))
			.containsExactly("ADMINISTRADOR");
		assertThat(dono.queryForObject("SELECT COUNT(*) FROM token_recuperacao_senha WHERE usuario_id = ?",
				Integer.class, admin.get("id")))
			.isOne();
		assertThat(dono.queryForMap("SELECT modo, organizacao_instalacao FROM instalacao"))
			.containsEntry("modo", "DEDICADO")
			.containsEntry("organizacao_instalacao", organizacao);
		assertThat(dono.queryForList("SELECT operacao FROM auditoria WHERE recurso_id = ?", String.class, organizacao))
			.contains("INSTALACAO_CONFIGURADA");
	}

	@Test
	void subidaRepetidaNaoDuplicaNada() {
		((SmartInitializingSingleton) context.getBean("installationBootstrap")).afterSingletonsInstantiated();
		context.getBean(InstallationModeGuard.class).verify();

		assertThat(dono.queryForObject("SELECT COUNT(*) FROM organizacao", Integer.class)).isOne();
		assertThat(dono.queryForObject("SELECT COUNT(*) FROM usuario", Integer.class)).isOne();
		assertThat(dono.queryForObject("SELECT COUNT(*) FROM membro_organizacao", Integer.class)).isOne();
		assertThat(dono.queryForObject("SELECT COUNT(*) FROM token_recuperacao_senha", Integer.class)).isOne();
	}

	@Test
	void cadastroAbertoERecusadoENaoHaOrganizacaoPessoal() {
		assertThatThrownBy(() -> registration.register(new RegisterUserRequest("Bruno Lima", "bruno@exemplo.com",
				"Senha#Forte1", "11144477735", UserType.COMUM, List.of())))
			.isInstanceOf(RegistrationByInvitationOnlyException.class);

		assertThat(dono.queryForObject("SELECT COUNT(*) FROM usuario WHERE email = 'bruno@exemplo.com'", Integer.class))
			.isZero();
		assertThat(dono.queryForObject("SELECT COUNT(*) FROM organizacao WHERE tipo = 'PESSOAL'", Integer.class))
			.isZero();
	}

	/** P21: o convite é o único caminho de cadastro, e a conta entra só na organização da instalação. */
	@Test
	void cadastroPorConviteEntraNaOrganizacaoDaInstalacaoSemPessoal() throws Exception {
		String segredo = "segredo-do-teste";
		String hash = HexFormat.of()
			.formatHex(MessageDigest.getInstance("SHA-256").digest(segredo.getBytes(StandardCharsets.UTF_8)));
		dono.update("INSERT INTO convite_organizacao (id, organizacao_id, email, papel, token_hash, criado_em, expira_em) "
				+ "VALUES (?, ?, 'carla@exemplo.com', 'REGISTRADOR', ?, now(), now() + interval '7 days')",
				UUID.randomUUID(), UUID.fromString(ORGANIZACAO), hash);
		try {
			UUID carla = registration.registerByInvitation(new RegisterByInvitationRequest(ORGANIZACAO + "." + segredo,
					"Carla Dias", "Senha#Forte1", "11144477735", UserType.COMUM, List.of())).id();

			assertThat(dono.queryForList("SELECT organizacao_id FROM membro_organizacao WHERE usuario_id = ?",
					UUID.class, carla)).containsExactly(UUID.fromString(ORGANIZACAO));
			assertThat(dono.queryForObject("SELECT COUNT(*) FROM organizacao WHERE tipo = 'PESSOAL'", Integer.class))
				.isZero();
		}
		finally {
			// Os outros testes contam as contas da instalação.
			dono.update("DELETE FROM usuario WHERE email = 'carla@exemplo.com'");
		}
	}

	@Test
	void criarOrganizacaoERecusado() {
		assertThatThrownBy(() -> creation.create(UUID.randomUUID(), "Outro", "ESCRITORIO"))
			.isInstanceOf(OrganizationCreationUnavailableException.class);
	}

}
