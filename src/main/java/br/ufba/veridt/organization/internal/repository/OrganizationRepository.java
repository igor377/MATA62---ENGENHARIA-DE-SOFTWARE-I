package br.ufba.veridt.organization.internal.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import br.ufba.veridt.organization.internal.domain.Organization;

public interface OrganizationRepository extends JpaRepository<Organization, UUID> {

	Optional<Organization> findByPersonalUserId(UUID userId);

}
