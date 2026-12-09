package br.ufba.veridt.credits.internal.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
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

	/**
	 * Troca os dados de faturamento dos pedidos antigos por valores neutros (PRIV-01). Pacote, valores, datas, status e
	 * UF ficam: sem os demais campos, a UF não identifica ninguém.
	 */
	@Modifying
	@Query(nativeQuery = true, value = """
			UPDATE pedido_credito SET fat_nome = 'REMOVIDO', fat_email = 'removido@removido.invalid',
				fat_telefone = '0000000000', fat_cpf = '00000000000', fat_cep = '00000000', fat_logradouro = 'REMOVIDO',
				fat_numero = '0', fat_complemento = NULL, fat_bairro = 'REMOVIDO', fat_cidade = 'REMOVIDO',
				faturamento_anonimizado_em = now()
			WHERE organizacao_id = :organizationId AND criado_em < :limit AND faturamento_anonimizado_em IS NULL
			""")
	int anonymizeBillingOlderThan(@Param("organizationId") UUID organizationId, @Param("limit") Instant limit);

	/** Trava o pedido: confirmações simultâneas do mesmo pagamento são aplicadas uma de cada vez. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT p FROM Purchase p WHERE p.id = :id")
	Optional<Purchase> findForUpdate(@Param("id") UUID id);

}
