package br.ufba.veridt.organization.internal.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import br.ufba.veridt.organization.internal.domain.Membership;
import br.ufba.veridt.shared.tenancy.Role;

public interface MembershipRepository extends JpaRepository<Membership, UUID> {

	List<Membership> findByUserId(UUID userId);

	Optional<Membership> findByOrganizationIdAndUserId(UUID organizationId, UUID userId);

	List<Membership> findByOrganizationIdOrderByJoinedAtAscIdAsc(UUID organizationId);

	long countByOrganizationIdAndRole(UUID organizationId, Role role);

	/**
	 * Organizações do usuário, da escolhida por último para a mais antiga; as nunca escolhidas vão para o fim. As levadas
	 * para outra instalação (TEN-11) ficam de fora.
	 */
	@Query("""
			SELECT new br.ufba.veridt.organization.internal.repository.MembershipView(m, o)
			FROM Membership m JOIN Organization o ON o.id = m.organizationId
			WHERE m.userId = :userId AND o.deactivatedAt IS NULL
			ORDER BY m.selectedAt DESC NULLS LAST, o.createdAt ASC, o.id ASC
			""")
	List<MembershipView> findViewsByUserId(@Param("userId") UUID userId);

}
