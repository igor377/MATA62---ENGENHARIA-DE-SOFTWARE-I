package br.ufba.veridt.organization.internal.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import br.ufba.veridt.organization.internal.domain.Invitation;
import jakarta.persistence.LockModeType;

public interface InvitationRepository extends JpaRepository<Invitation, UUID> {

	/** Trava o convite: dois aceites simultâneos do mesmo token não criam dois membros. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT i FROM Invitation i WHERE i.tokenHash = :tokenHash")
	Optional<Invitation> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("""
			SELECT i FROM Invitation i
			WHERE i.organizationId = :organizationId AND i.email = :email
				AND i.acceptedAt IS NULL AND i.revokedAt IS NULL
			""")
	Optional<Invitation> findPendingForUpdate(@Param("organizationId") UUID organizationId,
			@Param("email") String email);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("""
			SELECT i FROM Invitation i
			WHERE i.id = :id AND i.organizationId = :organizationId AND i.acceptedAt IS NULL AND i.revokedAt IS NULL
			""")
	Optional<Invitation> findPendingByIdForUpdate(@Param("organizationId") UUID organizationId, @Param("id") UUID id);

	@Query("""
			SELECT i FROM Invitation i
			WHERE i.organizationId = :organizationId AND i.acceptedAt IS NULL AND i.revokedAt IS NULL
			ORDER BY i.createdAt DESC, i.id
			""")
	List<Invitation> findPending(@Param("organizationId") UUID organizationId);

}
