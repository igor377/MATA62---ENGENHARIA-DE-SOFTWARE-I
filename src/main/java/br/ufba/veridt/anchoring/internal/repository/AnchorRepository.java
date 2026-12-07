package br.ufba.veridt.anchoring.internal.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import br.ufba.veridt.anchoring.AnchorKind;
import br.ufba.veridt.anchoring.AnchorProof;
import br.ufba.veridt.anchoring.AnchorState;
import br.ufba.veridt.anchoring.AnchorSubject;

/**
 * Tabela {@code ancoragem}. Tudo passa pelo RLS: quem chama precisa estar numa transação com a organização da
 * ancoragem no contexto (ou sem organização, para a cadeia de auditoria da instalação).
 */
@Repository
public class AnchorRepository {

	private static final String PROOF_COLUMNS = "tipo, referencia_id, estado, manifesto, sha256, solicitada_em, "
			+ "ancorada_em, carimbo, carimbo_em, autoridade_carimbo, certificados_carimbo, declaracao, assinatura, "
			+ "certificados_assinatura";

	private final JdbcTemplate jdbc;

	public AnchorRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** Um pedido já existente para o mesmo assunto fica como está. */
	public boolean insertIfAbsent(UUID id, UUID organizationId, AnchorSubject subject, byte[] manifest, String sha256,
			Instant now) {
		return jdbc.update("""
				INSERT INTO ancoragem (id, organizacao_id, tipo, referencia_id, estado, manifesto, sha256,
					proxima_tentativa_em, solicitada_em)
				VALUES (?, ?, ?, ?, 'PENDENTE', ?, ?, ?, ?)
				ON CONFLICT (tipo, referencia_id) DO NOTHING""", id, organizationId, subject.kind().name(),
				subject.referenceId(), manifest, sha256, utc(now), utc(now)) == 1;
	}

	public Optional<AnchorProof> find(AnchorSubject subject) {
		return jdbc.query("SELECT " + PROOF_COLUMNS + " FROM ancoragem WHERE tipo = ? AND referencia_id = ?",
				AnchorRepository::proof, subject.kind().name(), subject.referenceId()).stream().findFirst();
	}

	/** Ancoragens concluídas de um tipo, na ordem em que foram pedidas. */
	public List<AnchorProof> anchored(AnchorKind kind) {
		return jdbc.query("SELECT " + PROOF_COLUMNS + " FROM ancoragem WHERE tipo = ? AND estado = 'ANCORADA' "
				+ "ORDER BY solicitada_em, id", AnchorRepository::proof, kind.name());
	}

	/** Pendentes cuja vez chegou, das visíveis no contexto atual. */
	public List<UUID> due(int limit) {
		return jdbc.queryForList("""
				SELECT id FROM ancoragem
				WHERE estado = 'PENDENTE' AND proxima_tentativa_em <= now()
				ORDER BY proxima_tentativa_em, id
				LIMIT ?""", UUID.class, limit);
	}

	/**
	 * Reserva a ancoragem para uma tentativa: empurra a próxima tentativa para depois do prazo da tentativa, então
	 * outra rodada (agendada ou disparada pelo commit) não a pega ao mesmo tempo.
	 */
	public Optional<Claim> claim(UUID id, Instant leaseUntil) {
		return jdbc.query("""
				UPDATE ancoragem SET proxima_tentativa_em = ?
				WHERE id = ? AND estado = 'PENDENTE' AND proxima_tentativa_em <= now()
				RETURNING id, organizacao_id, tipo, referencia_id, manifesto, sha256, tentativas""",
				(rs, row) -> new Claim(rs.getObject("id", UUID.class), rs.getObject("organizacao_id", UUID.class),
						new AnchorSubject(AnchorKind.valueOf(rs.getString("tipo")),
								rs.getObject("referencia_id", UUID.class)),
						rs.getBytes("manifesto"), rs.getString("sha256"), rs.getInt("tentativas")),
				utc(leaseUntil), id)
			.stream()
			.findFirst();
	}

	public boolean complete(UUID id, Proofs proofs, Instant now) {
		return jdbc.update("""
				UPDATE ancoragem SET estado = 'ANCORADA', carimbo = ?, carimbo_em = ?, autoridade_carimbo = ?,
					certificados_carimbo = ?, declaracao = ?, assinatura = ?, certificados_assinatura = ?,
					ancorada_em = ?, ultimo_erro = NULL
				WHERE id = ? AND estado = 'PENDENTE'""", proofs.timestampToken(), utc(proofs.timestampedAt()),
				proofs.authority(), proofs.timestampCertificatesPem(), proofs.declaration(), proofs.signature(),
				proofs.signerCertificatesPem(), utc(now), id) == 1;
	}

	public void fail(UUID id, String code, Instant nextAttempt) {
		jdbc.update("""
				UPDATE ancoragem SET tentativas = tentativas + 1, ultimo_erro = ?, proxima_tentativa_em = ?
				WHERE id = ? AND estado = 'PENDENTE'""", code, utc(nextAttempt), id);
	}

	private static AnchorProof proof(ResultSet rs, int row) throws SQLException {
		return new AnchorProof(
				new AnchorSubject(AnchorKind.valueOf(rs.getString("tipo")), rs.getObject("referencia_id", UUID.class)),
				AnchorState.valueOf(rs.getString("estado")), rs.getBytes("manifesto"), rs.getString("sha256"),
				instant(rs, "solicitada_em"), instant(rs, "ancorada_em"), rs.getBytes("carimbo"),
				instant(rs, "carimbo_em"), rs.getString("autoridade_carimbo"), rs.getString("certificados_carimbo"),
				rs.getBytes("declaracao"), rs.getBytes("assinatura"), rs.getString("certificados_assinatura"));
	}

	private static Instant instant(ResultSet rs, String column) throws SQLException {
		Timestamp value = rs.getTimestamp(column);
		return value == null ? null : value.toInstant();
	}

	private static OffsetDateTime utc(Instant instant) {
		return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
	}

	/** Ancoragem reservada para uma tentativa. */
	public record Claim(UUID id, UUID organizationId, AnchorSubject subject, byte[] manifest, String sha256,
			int attempts) {
	}

	/** O que a tentativa obteve dos serviços externos. */
	public record Proofs(byte[] timestampToken, Instant timestampedAt, String authority,
			String timestampCertificatesPem, byte[] declaration, byte[] signature, String signerCertificatesPem) {
	}

}
