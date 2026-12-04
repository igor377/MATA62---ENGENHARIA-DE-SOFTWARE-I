package br.ufba.veridt.organization.internal.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import br.ufba.veridt.organization.internal.domain.Membership;

public interface MembershipRepository extends JpaRepository<Membership, UUID> {

	List<Membership> findByUserId(UUID userId);

	Optional<Membership> findByOrganizationIdAndUserId(UUID organizationId, UUID userId);

	/** Organizações do usuário, da escolhida por último para a mais antiga; as nunca escolhidas vão para o fim. */
	@Query("""
			SELECT new br.ufba.veridt.organization.internal.repository.MembershipView(m, o)
			FROM Membership m JOIN Organization o ON o.id = m.organizationId
			WHERE m.userId = :userId
			ORDER BY m.selectedAt DESC NULLS LAST, o.createdAt ASC, o.id ASC
			""")
	List<MembershipView> findViewsByUserId(@Param("userId") UUID userId);

}
