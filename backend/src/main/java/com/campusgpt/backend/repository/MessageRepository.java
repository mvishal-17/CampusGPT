package com.campusgpt.backend.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.campusgpt.backend.entity.Message;

public interface MessageRepository extends JpaRepository<Message, Long> {
    List<Message> findAllByChat_IdAndChat_Owner_IdOrderByCreatedAtAscIdAsc(Long chatId, Long ownerId);
}
