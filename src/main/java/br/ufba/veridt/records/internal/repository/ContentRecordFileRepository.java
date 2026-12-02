package br.ufba.veridt.records.internal.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import br.ufba.veridt.records.internal.domain.ContentRecordFile;

public interface ContentRecordFileRepository extends JpaRepository<ContentRecordFile, UUID> {

	List<ContentRecordFile> findByRecordIdOrderByPositionAsc(UUID recordId);

	boolean existsByStorageKey(String storageKey);

	@Query("SELECT COALESCE(MAX(f.position), 0) FROM ContentRecordFile f WHERE f.recordId = :recordId")
	int maxPosition(@Param("recordId") UUID recordId);

}
