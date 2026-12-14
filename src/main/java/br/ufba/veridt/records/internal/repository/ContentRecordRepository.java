package br.ufba.veridt.records.internal.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import br.ufba.veridt.records.internal.domain.ContentRecord;
import jakarta.persistence.LockModeType;

public interface ContentRecordRepository extends JpaRepository<ContentRecord, UUID>,
		JpaSpecificationExecutor<ContentRecord> {

	Optional<ContentRecord> findByIdAndOrganizationId(UUID id, UUID organizationId);

	/** Trava o registro: anexos e conclusões do mesmo registro são aplicados um de cada vez. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT r FROM ContentRecord r WHERE r.id = :id")
	Optional<ContentRecord> findForUpdate(@Param("id") UUID id);

}
