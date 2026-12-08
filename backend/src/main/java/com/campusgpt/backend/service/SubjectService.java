package com.campusgpt.backend.service;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.campusgpt.backend.dto.SubjectRequest;
import com.campusgpt.backend.dto.SubjectResponse;
import com.campusgpt.backend.entity.Subject;
import com.campusgpt.backend.entity.User;
import com.campusgpt.backend.exception.ConflictException;
import com.campusgpt.backend.exception.ResourceNotFoundException;
import com.campusgpt.backend.repository.DocumentRepository;
import com.campusgpt.backend.repository.SubjectRepository;
import com.campusgpt.backend.repository.UserRepository;

@Service
public class SubjectService {

    private final SubjectRepository subjectRepository;
    private final UserRepository userRepository;
    private final DocumentRepository documentRepository;

    public SubjectService(
            SubjectRepository subjectRepository, UserRepository userRepository, DocumentRepository documentRepository) {
        this.subjectRepository = subjectRepository;
        this.userRepository = userRepository;
        this.documentRepository = documentRepository;
    }

    @Transactional
    public SubjectResponse create(String email, SubjectRequest request) {
        User owner = findUser(email);
        ensureUniqueName(owner.getId(), request.name());
        Subject subject = new Subject();
        subject.setOwner(owner);
        apply(subject, request);
        return toResponse(subjectRepository.save(subject));
    }

    @Transactional(readOnly = true)
    public List<SubjectResponse> list(String email) {
        Long ownerId = findUser(email).getId();
        return subjectRepository.findAllByOwner_IdOrderByCreatedAtDesc(ownerId)
                .stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public SubjectResponse get(String email, Long id) {
        return toResponse(findSubject(email, id));
    }

    @Transactional
    public SubjectResponse update(String email, Long id, SubjectRequest request) {
        Subject subject = findSubject(email, id);
        String normalizedName = request.name().trim();
        if (!subject.getName().equalsIgnoreCase(normalizedName)) {
            ensureUniqueName(subject.getOwner().getId(), request.name());
        }
        apply(subject, request);
        return toResponse(subjectRepository.save(subject));
    }

    @Transactional
    public void delete(String email, Long id) {
        Subject subject = findSubject(email, id);
        if (documentRepository.existsBySubject_Id(id)) {
            throw new ConflictException("Subject cannot be deleted while it contains documents");
        }
        subjectRepository.delete(subject);
    }

    private User findUser(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
    }

    private Subject findSubject(String email, Long id) {
        Long ownerId = findUser(email).getId();
        return subjectRepository.findByIdAndOwner_Id(id, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("Subject not found"));
    }

    private void ensureUniqueName(Long ownerId, String name) {
        if (subjectRepository.existsByOwner_IdAndNameIgnoreCase(ownerId, name.trim())) {
            throw new ConflictException("Subject name already exists");
        }
    }

    private void apply(Subject subject, SubjectRequest request) {
        subject.setName(request.name().trim());
        subject.setDescription(request.description() == null ? null : request.description().trim());
    }

    private SubjectResponse toResponse(Subject subject) {
        return new SubjectResponse(subject.getId(), subject.getName(), subject.getDescription(),
                subject.getCreatedAt(), subject.getUpdatedAt());
    }
}
