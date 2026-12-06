package br.ufba.veridt.capture.internal.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import br.ufba.veridt.capture.internal.domain.CaptureSession;
import br.ufba.veridt.capture.internal.domain.CaptureState;
import jakarta.persistence.LockModeType;

/** Sessões de captura. Sob RLS: só a organização da transação aparece; chame dentro de uma transação. */
public interface CaptureSessionRepository extends JpaRepository<CaptureSession, UUID> {

	Optional<CaptureSession> findByOrganizationIdAndUserIdAndIdempotencyKey(UUID organizationId, UUID userId,
			String idempotencyKey);

	Optional<CaptureSession> findByIdAndOrganizationId(UUID id, UUID organizationId);

	List<CaptureSession> findByOrganizationIdAndStateIn(UUID organizationId, Collection<CaptureState> states);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select s from CaptureSession s where s.id = :id")
	Optional<CaptureSession> findForUpdate(@Param("id") UUID id);

}
