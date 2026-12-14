package br.ufba.veridt.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import br.ufba.veridt.TestcontainersConfiguration;
import br.ufba.veridt.identity.UserDirectory;
import br.ufba.veridt.identity.UserRegistered;
import br.ufba.veridt.identity.UserSessions;
import br.ufba.veridt.organization.internal.domain.Membership;
import br.ufba.veridt.organization.internal.domain.Organization;
import br.ufba.veridt.organization.internal.domain.OrganizationType;
import br.ufba.veridt.shared.tenancy.OrganizationContext;
import br.ufba.veridt.shared.tenancy.Role;
import br.ufba.veridt.shared.tenancy.TenantDatabase;
import br.ufba.veridt.organization.internal.repository.MembershipRepository;
import br.ufba.veridt.organization.internal.exception.OrganizationNotFoundException;
import br.ufba.veridt.organization.internal.repository.OrganizationRepository;
import br.ufba.veridt.organization.internal.service.MembershipService;
import br.ufba.veridt.shared.audit.AuditChainVerifier;
import br.ufba.veridt.shared.audit.AuditExporter;
import br.ufba.veridt.shared.audit.AuditLog;
import br.ufba.veridt.shared.ratelimit.AttemptLimiter;
import br.ufba.veridt.shared.audit.AuditRepository;

@ApplicationModuleTest
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@Import({ TestcontainersConfiguration.class, AuditLog.class, AuditRepository.class, AttemptLimiter.class, TenantDatabase.class })
class OrganizationModuleTests {

	/** Usados pela gestão de membros e convites, testada com o {@code identity} de verdade nos testes de rota. */
	@MockitoBean
	private UserDirectory userDirectory;

	@MockitoBean
	private UserSessions userSessions;

	/** Usados só pelas rotas da auditoria (AUD-02), testadas em AuditStreamTests com o contexto inteiro. */
	@MockitoBean
	private AuditChainVerifier auditChainVerifier;

	@MockitoBean
	private AuditExporter auditExporter;

	private static final String SEM_ADMINISTRADOR = "Organização sem administrador";
	private static final String PESSOAL_INVALIDA = "Organização pessoal deve ter só o dono";

	private final OrganizationRepository organizations;
	private final MembershipRepository memberships;
	private final JdbcTemplate jdbc;
	private final TransactionTemplate transaction;
	/** Transação do dono, que grava sem passar pelo RLS: os triggers são os mesmos para qualquer usuário. */
	private final TransactionTemplate dono;
	private final ApplicationEventPublisher events;
	private final MembershipService membershipService;

	OrganizationModuleTests(OrganizationRepository organizations, MembershipRepository memberships,
			@Qualifier(TestcontainersConfiguration.OWNER) JdbcTemplate jdbc, TransactionTemplate transaction, ApplicationEventPublisher events, MembershipService membershipService) {
		this.organizations = organizations;
		this.memberships = memberships;
		this.jdbc = jdbc;
		this.transaction = transaction;
		this.dono = TestcontainersConfiguration.transacaoDoDono(jdbc);
		this.events = events;
		this.membershipService = membershipService;
	}

	// ORG-03: organização ativa

	@Test
	void organizacaoPadraoEAPessoalAteOUsuarioEscolherOutra() {
		UUID ana = usuario();
		transaction.executeWithoutResult(status -> events.publishEvent(new UserRegistered(ana)));
		UUID pessoal = organizations.findByPersonalUserId(ana).orElseThrow().getId();
		UUID escritorio = dono.execute(status -> {
			UUID id = escritorio();
			membro(id, usuario(), "ADMINISTRADOR");
			membro(id, ana, "CONSULTA");
			return id;
		});

		assertThat(membershipService.defaultOrganization(ana))
			.contains(new OrganizationContext(pessoal, Role.ADMINISTRADOR));

		assertThat(membershipService.select(ana, escritorio.toString()))
			.isEqualTo(new OrganizationContext(escritorio, Role.CONSULTA));
		assertThat(membershipService.defaultOrganization(ana))
			.contains(new OrganizationContext(escritorio, Role.CONSULTA));
		assertThat(jdbc.queryForObject("SELECT papel FROM membro_organizacao WHERE organizacao_id = ? AND usuario_id = ?",
				String.class, escritorio, ana))
			.isEqualTo("CONSULTA");
	}

	@Test
	void escolherOrganizacaoDaQualNaoEMembroOuIdInvalidoNaoEncontra() {
		UUID ana = usuario();
		UUID escritorio = dono.execute(status -> {
			UUID id = escritorio();
			membro(id, usuario(), "ADMINISTRADOR");
			return id;
		});

		for (String id : List.of(escritorio.toString(), UUID.randomUUID().toString(), "x", escritorio.toString().toUpperCase())) {
			assertThatThrownBy(() -> membershipService.select(ana, id))
				.isInstanceOf(OrganizationNotFoundException.class);
		}
		assertThat(membershipService.defaultOrganization(ana)).isEmpty();
	}

	// ORG-02: organização pessoal no cadastro e para os usuários anteriores

	@Test
	void cadastroCriaAOrganizacaoPessoalNaMesmaTransacaoEAudita() {
		UUID ana = usuario();

		transaction.executeWithoutResult(status -> events.publishEvent(new UserRegistered(ana)));

		Organization pessoal = organizations.findByPersonalUserId(ana).orElseThrow();
		assertThat(pessoal.getType()).isEqualTo(OrganizationType.PESSOAL);
		assertThat(naOrganizacao(pessoal.getId(), () -> memberships.findByUserId(ana))).singleElement().satisfies(membro -> {
			assertThat(membro.getOrganizationId()).isEqualTo(pessoal.getId());
			assertThat(membro.getRole()).isEqualTo(Role.ADMINISTRADOR);
		});
		assertThat(jdbc.queryForList("SELECT operacao FROM auditoria WHERE recurso_id = ? AND usuario_id = ?",
				String.class, pessoal.getId(), ana))
			.containsExactly("ORGANIZACAO_PESSOAL_CRIADA");
	}

	@Test
	void eventoRepetidoNaoCriaSegundaOrganizacaoPessoal() {
		UUID ana = usuario();

		transaction.executeWithoutResult(status -> events.publishEvent(new UserRegistered(ana)));
		transaction.executeWithoutResult(status -> events.publishEvent(new UserRegistered(ana)));

		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM organizacao WHERE usuario_pessoal_id = ?", Integer.class,
				ana))
			.isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM membro_organizacao WHERE usuario_id = ?", Integer.class,
				ana))
			.isEqualTo(1);
	}

	@Test
	void migracaoCriaAOrganizacaoPessoalDosUsuariosAnterioresSemDuplicar() {
		UUID comOrganizacao = usuario();
		transaction.executeWithoutResult(status -> events.publishEvent(new UserRegistered(comOrganizacao)));
		UUID antigo1 = usuario();
		UUID antigo2 = usuario();

		Integer criadas = dono
			.execute(status -> jdbc.queryForObject("SELECT criar_organizacoes_pessoais_pendentes()", Integer.class));
		Integer deNovo = dono
			.execute(status -> jdbc.queryForObject("SELECT criar_organizacoes_pessoais_pendentes()", Integer.class));

		// Outros testes da classe podem ter deixado usuários sem organização: conta-se ao menos os dois antigos.
		assertThat(criadas).isGreaterThanOrEqualTo(2);
		assertThat(deNovo).isZero();
		for (UUID usuario : List.of(comOrganizacao, antigo1, antigo2)) {
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM organizacao WHERE usuario_pessoal_id = ?",
					Integer.class, usuario))
				.isEqualTo(1);
			assertThat(jdbc.queryForList("SELECT papel FROM membro_organizacao WHERE usuario_id = ?", String.class,
					usuario))
				.containsExactly("ADMINISTRADOR");
		}
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM usuario u WHERE NOT EXISTS "
				+ "(SELECT 1 FROM organizacao o WHERE o.usuario_pessoal_id = u.id)", Integer.class))
			.isZero();
	}

	@Test
	void escritorioComAdministradorEGravadoELidoPeloRepositorio() {
		UUID ana = usuario();
		UUID bruno = usuario();
		Organization escritorio = Organization.shared(OrganizationType.ESCRITORIO, "Souza Advogados", Instant.now());

		naOrganizacao(escritorio.getId(), () -> {
			organizations.save(escritorio);
			memberships.save(new Membership(escritorio.getId(), ana, Role.ADMINISTRADOR, Instant.now()));
			return memberships.save(new Membership(escritorio.getId(), bruno, Role.CONSULTA, Instant.now()));
		});

		assertThat(organizations.findById(escritorio.getId())).get()
			.satisfies(org -> {
				assertThat(org.getType()).isEqualTo(OrganizationType.ESCRITORIO);
				assertThat(org.getName()).isEqualTo("Souza Advogados");
				assertThat(org.getPersonalUserId()).isNull();
			});
		assertThat(naOrganizacao(escritorio.getId(), () -> memberships.findByUserId(bruno))).singleElement()
			.satisfies(membro -> assertThat(membro.getRole()).isEqualTo(Role.CONSULTA));
	}

	@Test
	void organizacaoPessoalTemSoODonoComoAdministrador() {
		UUID ana = usuario();
		Organization pessoal = Organization.personal(ana, Instant.now());

		naOrganizacao(pessoal.getId(), () -> {
			organizations.save(pessoal);
			return memberships.save(new Membership(pessoal.getId(), ana, Role.ADMINISTRADOR, Instant.now()));
		});

		assertThat(organizations.findByPersonalUserId(ana)).get()
			.satisfies(org -> assertThat(org.getName()).isNull());
	}

	@Test
	void organizacaoSemAdministradorERecusadaNoCommit() {
		UUID ana = usuario();

		assertThatThrownBy(() -> dono.executeWithoutResult(status -> {
			UUID org = escritorio();
			membro(org, ana, "REGISTRADOR");
		})).hasStackTraceContaining(SEM_ADMINISTRADOR);
		assertThatThrownBy(() -> dono.executeWithoutResult(status -> escritorio()))
			.hasStackTraceContaining(SEM_ADMINISTRADOR);
	}

	@Test
	void ultimoAdministradorNaoPodeSerRebaixadoNemRemovido() {
		UUID ana = usuario();
		UUID bruno = usuario();
		UUID org = dono.execute(status -> {
			UUID id = escritorio();
			membro(id, ana, "ADMINISTRADOR");
			membro(id, bruno, "REGISTRADOR");
			return id;
		});

		assertThatThrownBy(() -> dono.executeWithoutResult(status -> jdbc.update(
				"UPDATE membro_organizacao SET papel = 'CONSULTA' WHERE organizacao_id = ? AND usuario_id = ?", org, ana)))
			.hasStackTraceContaining(SEM_ADMINISTRADOR);
		assertThatThrownBy(() -> dono.executeWithoutResult(status -> jdbc
			.update("DELETE FROM membro_organizacao WHERE organizacao_id = ? AND usuario_id = ?", org, ana)))
			.hasStackTraceContaining(SEM_ADMINISTRADOR);

		// Promover outro antes de rebaixar funciona.
		dono.executeWithoutResult(status -> {
			jdbc.update("UPDATE membro_organizacao SET papel = 'ADMINISTRADOR' WHERE usuario_id = ?", bruno);
			jdbc.update("UPDATE membro_organizacao SET papel = 'CONSULTA' WHERE usuario_id = ?", ana);
		});
	}

	@Test
	void remocoesConcorrentesDeAdministradoresNaoDeixamAOrganizacaoSemNenhum() throws Exception {
		UUID ana = usuario();
		UUID bruno = usuario();
		UUID org = dono.execute(status -> {
			UUID id = escritorio();
			membro(id, ana, "ADMINISTRADOR");
			membro(id, bruno, "ADMINISTRADOR");
			return id;
		});

		// As duas transações apagam antes de qualquer uma commitar: sem a trava, cada uma veria o outro admin.
		CyclicBarrier ambasApagaram = new CyclicBarrier(2);
		List<Future<?>> tarefas = new ArrayList<>();
		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			for (UUID usuario : List.of(ana, bruno)) {
				tarefas.add(executor.submit(() -> dono.executeWithoutResult(status -> {
					jdbc.update("DELETE FROM membro_organizacao WHERE organizacao_id = ? AND usuario_id = ?", org,
							usuario);
					aguardar(ambasApagaram);
				})));
			}
			int falhas = 0;
			for (Future<?> tarefa : tarefas) {
				try {
					tarefa.get(30, TimeUnit.SECONDS);
				}
				catch (java.util.concurrent.ExecutionException e) {
					assertThat(e.getCause()).hasStackTraceContaining(SEM_ADMINISTRADOR);
					falhas++;
				}
			}
			assertThat(falhas).isEqualTo(1);
		}
		assertThat(jdbc.queryForObject(
				"SELECT COUNT(*) FROM membro_organizacao WHERE organizacao_id = ? AND papel = 'ADMINISTRADOR'",
				Integer.class, org))
			.isEqualTo(1);
	}

	@Test
	void organizacaoPessoalRecusaOutroMembroOutroDonoEOutroPapel() {
		UUID ana = usuario();
		UUID bruno = usuario();
		UUID org = dono.execute(status -> {
			UUID id = pessoal(ana);
			membro(id, ana, "ADMINISTRADOR");
			return id;
		});

		assertThatThrownBy(() -> dono.executeWithoutResult(status -> membro(org, bruno, "CONSULTA")))
			.hasStackTraceContaining(PESSOAL_INVALIDA);
		assertThatThrownBy(() -> dono.executeWithoutResult(status -> {
			UUID id = pessoal(bruno);
			membro(id, ana, "ADMINISTRADOR");
		})).hasStackTraceContaining(PESSOAL_INVALIDA);
		assertThatThrownBy(() -> dono.executeWithoutResult(status -> {
			UUID outro = usuario();
			UUID id = pessoal(outro);
			membro(id, outro, "ADMINISTRADOR");
			membro(id, ana, "ADMINISTRADOR");
		})).hasStackTraceContaining(PESSOAL_INVALIDA);
	}

	@Test
	void usuarioTemUmaUnicaOrganizacaoPessoal() {
		UUID ana = usuario();
		dono.executeWithoutResult(status -> membro(pessoal(ana), ana, "ADMINISTRADOR"));

		assertThatThrownBy(() -> dono.executeWithoutResult(status -> membro(pessoal(ana), ana, "ADMINISTRADOR")))
			.hasStackTraceContaining("organizacao_usuario_pessoal_uk");
	}

	@Test
	void tipoEDonoDaOrganizacaoEUsuarioDoMembroNaoMudam() {
		UUID ana = usuario();
		UUID bruno = usuario();
		UUID org = dono.execute(status -> {
			UUID id = escritorio();
			membro(id, ana, "ADMINISTRADOR");
			return id;
		});

		assertThatThrownBy(() -> jdbc.update("UPDATE organizacao SET tipo = 'INSTITUICAO_PUBLICA' WHERE id = ?", org))
			.hasStackTraceContaining("Tipo e dono da organização não podem ser alterados");
		assertThatThrownBy(() -> jdbc.update("UPDATE membro_organizacao SET usuario_id = ? WHERE organizacao_id = ?",
				bruno, org))
			.hasStackTraceContaining("Só o papel de um membro pode ser alterado");
		jdbc.update("UPDATE organizacao SET nome = 'Novo nome' WHERE id = ?", org);
	}

	@Test
	void mesmoUsuarioNaoEntraDuasVezesNaMesmaOrganizacao() {
		UUID ana = usuario();

		assertThatThrownBy(() -> dono.executeWithoutResult(status -> {
			UUID id = escritorio();
			membro(id, ana, "ADMINISTRADOR");
			membro(id, ana, "CONSULTA");
		})).hasStackTraceContaining("membro_organizacao_uk");
	}

	@Test
	void papelOuTipoDesconhecidoERecusado() {
		UUID ana = usuario();

		assertThatThrownBy(() -> dono.executeWithoutResult(status -> membro(escritorio(), ana, "DONO")))
			.hasStackTraceContaining("membro_organizacao_papel_ck");
		assertThatThrownBy(() -> jdbc.update(
				"INSERT INTO organizacao (id, tipo, nome, criado_em) VALUES (?, 'EMPRESA', 'X', now())",
				UUID.randomUUID()))
			.hasStackTraceContaining("organizacao_tipo_ck");
	}

	@Test
	void apagarUsuarioNaoConfirmadoLevaAOrganizacaoPessoal() {
		UUID ana = usuario();
		UUID org = dono.execute(status -> {
			UUID id = pessoal(ana);
			membro(id, ana, "ADMINISTRADOR");
			return id;
		});

		dono.executeWithoutResult(status -> jdbc.update("DELETE FROM usuario WHERE id = ?", ana));

		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM organizacao WHERE id = ?", Integer.class, org)).isZero();
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM membro_organizacao WHERE organizacao_id = ?",
				Integer.class, org))
			.isZero();
	}

	private UUID usuario() {
		UUID id = UUID.randomUUID();
		String cpf = String.format("%011d", ThreadLocalRandom.current().nextLong(100_000_000_000L));
		jdbc.update("INSERT INTO usuario (id, nome_completo, email, senha_hash, cpf, tipo, criado_em) "
				+ "VALUES (?, 'Teste', ?, 'hash', ?, 'COMUM', now())", id, id + "@exemplo.com", cpf);
		return id;
	}

	private UUID escritorio() {
		UUID id = UUID.randomUUID();
		jdbc.update("INSERT INTO organizacao (id, tipo, nome, criado_em) VALUES (?, 'ESCRITORIO', 'Escritório', now())",
				id);
		return id;
	}

	private UUID pessoal(UUID dono) {
		UUID id = UUID.randomUUID();
		jdbc.update("INSERT INTO organizacao (id, tipo, usuario_pessoal_id, criado_em) VALUES (?, 'PESSOAL', ?, now())",
				id, dono);
		return id;
	}

	private void membro(UUID organizacao, UUID usuario, String papel) {
		jdbc.update("INSERT INTO membro_organizacao (id, organizacao_id, usuario_id, papel, entrou_em) "
				+ "VALUES (?, ?, ?, ?, now())", UUID.randomUUID(), organizacao, usuario, papel);
	}

	/**
	 * Numa transação com a organização definida: o RLS só mostra e só aceita membros dela. Consultas derivadas dos
	 * repositórios não abrem transação sozinhas.
	 */
	private <T> T naOrganizacao(UUID organizacao, Supplier<T> tarefa) {
		return OrganizationContext.callAs(new OrganizationContext(organizacao, Role.ADMINISTRADOR),
				() -> transaction.execute(status -> tarefa.get()));
	}

	private static void aguardar(CyclicBarrier barreira) {
		try {
			barreira.await(10, TimeUnit.SECONDS);
		}
		catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

}
