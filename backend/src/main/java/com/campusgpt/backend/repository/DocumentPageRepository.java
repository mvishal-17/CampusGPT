package com.campusgpt.backend.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.campusgpt.backend.entity.DocumentPage;

public interface DocumentPageRepository extends JpaRepository<DocumentPage, Long> {
    List<DocumentPage> findAllByDocument_IdOrderByPageNumberAsc(Long documentId);

    @Modifying
    @Transactional
    @Query("delete from DocumentPage page where page.document.id = :documentId")
    void deleteAllByDocumentId(@Param("documentId") Long documentId);
}
