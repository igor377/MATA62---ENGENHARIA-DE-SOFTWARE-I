package br.ufba.veridt.organization.internal.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import br.ufba.veridt.organization.internal.domain.Organization;

public interface OrganizationRepository extends JpaRepository<Organization, UUID> {

	Optional<Organization> findByPersonalUserId(UUID userId);

	/**
	 * Trava a organização antes de contar os administradores, como a verificação da V9: duas remoções simultâneas de
	 * administradores passam a ser verificadas uma depois da outra. {@code FOR NO KEY UPDATE}, e não
	 * {@code FOR UPDATE}, para não conflitar com o {@code FOR KEY SHARE} das chaves estrangeiras dos membros.
	 */
	@Query(value = "SELECT id FROM organizacao WHERE id = :id FOR NO KEY UPDATE", nativeQuery = true)
	Optional<UUID> lockForMemberChange(@Param("id") UUID id);

}
