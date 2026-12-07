package br.ufba.veridt.credits.internal.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import br.ufba.veridt.credits.internal.domain.Purchase;
import br.ufba.veridt.credits.internal.domain.PurchaseStatus;
import jakarta.persistence.LockModeType;

public interface PurchaseRepository extends JpaRepository<Purchase, UUID> {

	Optional<Purchase> findByIdAndOrganizationId(UUID id, UUID organizationId);

	/** A chave é única por usuário (V6), em qualquer organização. */
	Optional<Purchase> findByUserIdAndIdempotencyKey(UUID userId, String idempotencyKey);

	Page<Purchase> findByOrganizationIdOrderByCreatedAtDesc(UUID organizationId, Pageable pageable);

	/** Pendentes mais antigos primeiro, para a reconciliação (CRE-06). */
	List<Purchase> findTop50ByOrganizationIdAndStatusOrderByCreatedAtAsc(UUID organizationId, PurchaseStatus status);

	/** Trava o pedido: confirmações simultâneas do mesmo pagamento são aplicadas uma de cada vez. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT p FROM Purchase p WHERE p.id = :id")
	Optional<Purchase> findForUpdate(@Param("id") UUID id);

}
