package com.campusgpt.backend.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.campusgpt.backend.entity.Subject;

public interface SubjectRepository extends JpaRepository<Subject, Long> {
    List<Subject> findAllByOwner_IdOrderByCreatedAtDesc(Long ownerId);

    Optional<Subject> findByIdAndOwner_Id(Long id, Long ownerId);

    boolean existsByOwner_IdAndNameIgnoreCase(Long ownerId, String name);
}
