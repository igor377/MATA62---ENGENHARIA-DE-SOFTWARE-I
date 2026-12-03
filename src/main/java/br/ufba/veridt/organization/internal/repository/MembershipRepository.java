package br.ufba.veridt.organization.internal.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import br.ufba.veridt.organization.internal.domain.Membership;

public interface MembershipRepository extends JpaRepository<Membership, UUID> {

	List<Membership> findByUserId(UUID userId);

	Optional<Membership> findByOrganizationIdAndUserId(UUID organizationId, UUID userId);

}
