package com.campusgpt.backend.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;

import com.campusgpt.backend.entity.Document;

public interface DocumentRepository extends JpaRepository<Document, Long> {
    List<Document> findAllByOwner_IdOrderByUploadedAtDesc(Long ownerId);

    List<Document> findAllByOwner_IdAndSubject_IdOrderByUploadedAtDesc(
            Long ownerId, Long subjectId);

    List<Document> findAllByIdInAndOwner_IdAndSubject_Id(
            List<Long> ids, Long ownerId, Long subjectId);

    Optional<Document> findByIdAndOwner_Id(Long id, Long ownerId);

    @EntityGraph(attributePaths = {"owner", "subject"})
    Optional<Document> findWithOwnerAndSubjectById(Long id);

    boolean existsBySubject_Id(Long subjectId);
}
