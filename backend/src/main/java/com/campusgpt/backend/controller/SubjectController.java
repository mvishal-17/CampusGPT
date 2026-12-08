package com.campusgpt.backend.controller;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.validation.annotation.Validated;

import com.campusgpt.backend.dto.SubjectRequest;
import com.campusgpt.backend.dto.SubjectResponse;
import com.campusgpt.backend.service.SubjectService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

@RestController
@RequestMapping("/api/subjects")
@Validated
public class SubjectController {

    private final SubjectService subjectService;

    public SubjectController(SubjectService subjectService) {
        this.subjectService = subjectService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SubjectResponse create(Authentication authentication, @Valid @RequestBody SubjectRequest request) {
        return subjectService.create(authentication.getName(), request);
    }

    @GetMapping
    public List<SubjectResponse> list(Authentication authentication) {
        return subjectService.list(authentication.getName());
    }

    @GetMapping("/{id}")
    public SubjectResponse get(Authentication authentication, @PathVariable @Positive Long id) {
        return subjectService.get(authentication.getName(), id);
    }

    @PutMapping("/{id}")
    public SubjectResponse update(
            Authentication authentication, @PathVariable @Positive Long id, @Valid @RequestBody SubjectRequest request) {
        return subjectService.update(authentication.getName(), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(Authentication authentication, @PathVariable @Positive Long id) {
        subjectService.delete(authentication.getName(), id);
    }
}
