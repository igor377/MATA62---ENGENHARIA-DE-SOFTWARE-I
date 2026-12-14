package br.ufba.veridt.shared.audit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import br.ufba.veridt.shared.tenancy.OrganizationContext;

/**
 * Percorre a cadeia de hashes de um fluxo da auditoria e devolve o primeiro elo quebrado. Reimplementa em Java os
 * formatos canônicos da V7 (formato 1) e da V17 (formato 2), sem usar as funções do banco: assim também confere que o
 * formato documentado é o que o banco calcula. Detecta alteração pontual; quem pode recalcular a cadeia inteira não é
 * detectado sem uma âncora externa (ANC-04).
 * <p>
 * Lê cada fluxo com a organização dele definida, como o Row-Level Security exige (P16): nenhuma no da instalação.
 */
@Component
public class AuditChainVerifier {

	private static final int PAGE_SIZE = 1000;

	private static final String GENESIS = "GENESE_ORGANIZACAO";

	private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSS'Z'");

	private static final String COLUMNS = """
			seq, id, ocorrido_em, organizacao_id, papel, usuario_id, operacao, resultado, recurso_id, detalhe,
			host(ip_origem) AS ip, agente_usuario, origem_compromisso, requisicao_id, versao_formato, hash_anterior, hash
			""";

	private final JdbcTemplate jdbc;
	private final TransactionTemplate snapshot;

	public AuditChainVerifier(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
		this.jdbc = jdbc;
		this.snapshot = new TransactionTemplate(transactionManager);
		// Uma única foto do banco: inserts durante a verificação não aparecem pela metade.
		this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
		this.snapshot.setReadOnly(true);
	}

	/** Fluxo da instalação. Vazio quando a cadeia está íntegra. */
	public Optional<ChainBreak> verify() {
		return verify(AuditStream.installation());
	}

	/** Vazio quando a cadeia do fluxo está íntegra (ou o fluxo ainda não existe). */
	public Optional<ChainBreak> verify(AuditStream stream) {
		return OrganizationContext.callAs(stream.readContext(),
				() -> snapshot.execute(status -> Optional.ofNullable(findFirstBreak(stream))));
	}

	/** Organizações que têm fluxo (a tabela das cabeças não tem RLS). */
	public List<UUID> organizationStreams() {
		return jdbc.queryForList("SELECT organizacao_id FROM auditoria_cadeia WHERE organizacao_id IS NOT NULL ORDER BY id",
				UUID.class);
	}

	/**
	 * Confere se a gênese do fluxo da organização aponta para um elo existente do fluxo da instalação: o
	 * {@code hash_anterior} dela tem de ser o hash da linha da instalação cuja posição está no detalhe.
	 */
	public Optional<ChainBreak> verifyGenesisLink(UUID organizationId) {
		AuditStream stream = AuditStream.organization(organizationId);
		List<Map<String, Object>> genesis = OrganizationContext.callAs(stream.readContext(),
				() -> snapshot.execute(status -> jdbc.queryForList(
						"SELECT detalhe, hash_anterior FROM auditoria WHERE organizacao_id = ? AND seq = 1",
						organizationId)));
		if (genesis.isEmpty()) {
			return Optional.empty();
		}
		String detail = (String) genesis.getFirst().get("detalhe");
		String previousHash = (String) genesis.getFirst().get("hash_anterior");
		long installationSeq;
		try {
			installationSeq = Long.parseLong(detail.substring("INSTALACAO:".length()));
		}
		catch (RuntimeException ex) {
			return Optional.of(new ChainBreak(organizationId, 1, ChainBreak.Reason.GENESE_SEM_ELO));
		}
		List<String> installationHash = OrganizationContext.callAs(null,
				() -> snapshot.execute(status -> jdbc.queryForList(
						"SELECT hash FROM auditoria WHERE organizacao_id IS NULL AND seq = ?", String.class,
						installationSeq)));
		if ((installationHash.size() != 1 || !installationHash.getFirst().equals(previousHash))
				&& !cameFromAnotherInstallation(stream, installationSeq, previousHash)) {
			return Optional.of(new ChainBreak(organizationId, 1, ChainBreak.Reason.GENESE_SEM_ELO));
		}
		return Optional.empty();
	}

	/** Organização importada (TEN-11): o elo está na cadeia da origem, guardado na importação. */
	private boolean cameFromAnotherInstallation(AuditStream stream, long installationSeq, String hash) {
		Integer matches = OrganizationContext.callAs(stream.readContext(),
				() -> snapshot.execute(status -> jdbc.queryForObject(
						"SELECT count(*) FROM origem_organizacao WHERE organizacao_id = ? AND instalacao_seq = ? "
								+ "AND hash_instalacao = ?",
						Integer.class, stream.organizationId(), installationSeq, hash)));
		return matches != null && matches > 0;
	}

	private ChainBreak findFirstBreak(AuditStream stream) {
		UUID organizationId = stream.organizationId();
		String previous = stream.isInstallation() ? legacyDigest() : null;
		long expectedSeq = 1;
		long lastSeq = 0;
		while (true) {
			List<Row> page = jdbc.query("SELECT " + COLUMNS + " FROM auditoria "
					+ "WHERE organizacao_id IS NOT DISTINCT FROM CAST(? AS UUID) AND seq > ? ORDER BY seq LIMIT ?",
					AuditChainVerifier::row, organizationId, lastSeq, PAGE_SIZE);
			for (Row row : page) {
				if (row.seq() != expectedSeq) {
					return new ChainBreak(organizationId, expectedSeq, ChainBreak.Reason.SEQ_AUSENTE);
				}
				if (previous == null) {
					// Gênese da organização: aponta para o fluxo da instalação, conferido por verifyGenesisLink.
					if (!GENESIS.equals(row.operation())) {
						return new ChainBreak(organizationId, row.seq(), ChainBreak.Reason.GENESE_SEM_ELO);
					}
				}
				else if (!previous.equals(row.previousHash())) {
					return new ChainBreak(organizationId, row.seq(), row.seq() == 1 && stream.isInstallation()
							? ChainBreak.Reason.LEGADO_DIVERGENTE : ChainBreak.Reason.ELO_ANTERIOR_DIVERGENTE);
				}
				if (!sha256(serialize(row)).equals(row.hash())) {
					return new ChainBreak(organizationId, row.seq(), ChainBreak.Reason.HASH_DIVERGENTE);
				}
				previous = row.hash();
				lastSeq = row.seq();
				expectedSeq++;
			}
			if (page.size() < PAGE_SIZE) {
				break;
			}
		}
		List<Map<String, Object>> head = jdbc.queryForList("SELECT ultima_seq, ultimo_hash FROM auditoria_cadeia "
				+ "WHERE organizacao_id IS NOT DISTINCT FROM CAST(? AS UUID)", organizationId);
		if (head.isEmpty()) {
			return lastSeq == 0 ? null : new ChainBreak(organizationId, lastSeq, ChainBreak.Reason.CABECA_DIVERGENTE);
		}
		long headSeq = ((Number) head.getFirst().get("ultima_seq")).longValue();
		Object headHash = head.getFirst().get("ultimo_hash");
		// Fluxo de organização sem linhas visíveis: a cabeça precisa estar no começo.
		boolean headMatches = headSeq == lastSeq && (lastSeq == 0 || headHash.equals(previous));
		if (!headMatches) {
			return new ChainBreak(organizationId, lastSeq, ChainBreak.Reason.CABECA_DIVERGENTE);
		}
		return null;
	}

	/** Resumo das linhas anteriores à V7, na mesma ordem usada pela migration. */
	private String legacyDigest() {
		MessageDigest digest = newDigest();
		jdbc.query("SELECT " + COLUMNS + " FROM auditoria WHERE seq IS NULL ORDER BY ocorrido_em, id",
				(ResultSet rs) -> {
					digest.update(serialize(row(rs, 0)).getBytes(StandardCharsets.UTF_8));
				});
		return HexFormat.of().formatHex(digest.digest());
	}

	static String serialize(Row row) {
		return row.formatVersion() == null ? serializeV1(row) : serializeV2(row);
	}

	/** Formato 1 (V7): seq, id, ocorrido_em, usuario_id, operacao, resultado, recurso_id, detalhe, IP, user-agent, requisicao_id, hash_anterior. */
	private static String serializeV1(Row row) {
		StringBuilder text = new StringBuilder();
		field(text, row.seq() == null ? null : row.seq().toString());
		field(text, string(row.id()));
		field(text, timestamp(row.occurredAt()));
		field(text, string(row.userId()));
		field(text, row.operation());
		field(text, row.result());
		field(text, string(row.resourceId()));
		field(text, row.detail());
		field(text, row.clientIp());
		field(text, row.userAgent());
		field(text, string(row.requestId()));
		field(text, row.previousHash());
		return text.toString();
	}

	/**
	 * Formato 2 (V17): versão, seq, id, ocorrido_em, organizacao_id, papel, usuario_id, operacao, resultado, recurso_id,
	 * detalhe, origem_compromisso, requisicao_id, hash_anterior. IP e user-agent ficam fora (AUD-03).
	 */
	private static String serializeV2(Row row) {
		StringBuilder text = new StringBuilder();
		field(text, row.formatVersion().toString());
		field(text, row.seq() == null ? null : row.seq().toString());
		field(text, string(row.id()));
		field(text, timestamp(row.occurredAt()));
		field(text, string(row.organizationId()));
		field(text, row.role());
		field(text, string(row.userId()));
		field(text, row.operation());
		field(text, row.result());
		field(text, string(row.resourceId()));
		field(text, row.detail());
		field(text, row.originCommitment());
		field(text, string(row.requestId()));
		field(text, row.previousHash());
		return text.toString();
	}

	private static String timestamp(OffsetDateTime value) {
		return value == null ? null : TIMESTAMP.format(value.withOffsetSameInstant(ZoneOffset.UTC));
	}

	/** {@code <tamanho em caracteres>:<valor>;} ou {@code -;} para nulo, como {@code auditoria_campo}. */
	static void field(StringBuilder text, String value) {
		if (value == null) {
			text.append("-;");
		}
		else {
			text.append(value.codePointCount(0, value.length())).append(':').append(value).append(';');
		}
	}

	private static String string(UUID value) {
		return value == null ? null : value.toString();
	}

	static String sha256(String text) {
		return sha256(text.getBytes(StandardCharsets.UTF_8));
	}

	static String sha256(byte[] bytes) {
		return HexFormat.of().formatHex(newDigest().digest(bytes));
	}

	private static MessageDigest newDigest() {
		try {
			return MessageDigest.getInstance("SHA-256");
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static Row row(ResultSet rs, int rowNum) throws SQLException {
		long seq = rs.getLong("seq");
		Long sequence = rs.wasNull() ? null : seq;
		int version = rs.getInt("versao_formato");
		Integer formatVersion = rs.wasNull() ? null : version;
		return new Row(sequence, rs.getObject("id", UUID.class), rs.getObject("ocorrido_em", OffsetDateTime.class),
				rs.getObject("organizacao_id", UUID.class), rs.getString("papel"),
				rs.getObject("usuario_id", UUID.class), rs.getString("operacao"), rs.getString("resultado"),
				rs.getObject("recurso_id", UUID.class), rs.getString("detalhe"), rs.getString("ip"),
				rs.getString("agente_usuario"), rs.getString("origem_compromisso"),
				rs.getObject("requisicao_id", UUID.class), formatVersion, rs.getString("hash_anterior"),
				rs.getString("hash"));
	}

	record Row(Long seq, UUID id, OffsetDateTime occurredAt, UUID organizationId, String role, UUID userId,
			String operation, String result, UUID resourceId, String detail, String clientIp, String userAgent,
			String originCommitment, UUID requestId, Integer formatVersion, String previousHash, String hash) {
	}

	/**
	 * Primeiro elo quebrado de um fluxo: a organização (nula no da instalação), a posição ({@code seq}) e o motivo.
	 */
	public record ChainBreak(UUID organizationId, long seq, Reason reason) {

		/** Quebra no fluxo da instalação. */
		public ChainBreak(long seq, Reason reason) {
			this(null, seq, reason);
		}

		public enum Reason {

			/** Falta uma posição: uma linha foi apagada ou inserida sem o trigger. */
			SEQ_AUSENTE,
			/** O hash anterior gravado não é o hash da linha anterior. */
			ELO_ANTERIOR_DIVERGENTE,
			/** O conteúdo da linha não bate com o hash dela. */
			HASH_DIVERGENTE,
			/** Uma linha anterior à V7 foi alterada, apagada ou inserida. */
			LEGADO_DIVERGENTE,
			/** A cabeça da cadeia não aponta para a última linha. */
			CABECA_DIVERGENTE,
			/** O fluxo da organização não começa por uma gênese que aponte para um elo do fluxo da instalação. */
			GENESE_SEM_ELO

		}

	}

}
