package com.campusgpt.backend.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.campusgpt.backend.entity.Chat;

public interface ChatRepository extends JpaRepository<Chat, Long> {
    List<Chat> findAllByOwner_IdOrderByUpdatedAtDesc(Long ownerId);

    Optional<Chat> findByIdAndOwner_Id(Long id, Long ownerId);
}
