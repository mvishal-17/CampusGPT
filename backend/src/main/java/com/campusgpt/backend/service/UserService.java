package com.campusgpt.backend.service;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.util.Locale;

import com.campusgpt.backend.dto.AccountDetailsResponse;
import com.campusgpt.backend.dto.PasswordChangeRequest;
import com.campusgpt.backend.dto.ProfileUpdateRequest;
import com.campusgpt.backend.dto.UserRegistrationRequest;
import com.campusgpt.backend.dto.UserResponse;
import com.campusgpt.backend.entity.User;
import com.campusgpt.backend.exception.ConflictException;
import com.campusgpt.backend.exception.ResourceNotFoundException;
import com.campusgpt.backend.repository.UserRepository;

@Service
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    // Constructor injection
    public UserService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder) {

        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional(readOnly = true)
    public UserResponse getProfile(String email) {
        return toUserResponse(findByEmail(email));
    }

    @Transactional(readOnly = true)
    public AccountDetailsResponse getAccountDetails(String email) {
        User user = findByEmail(email);
        return new AccountDetailsResponse(user.getId(), user.getName(), user.getEmail(), user.getCreatedAt());
    }

    @Transactional
    public UserResponse updateProfile(String currentEmail, ProfileUpdateRequest request) {
        User user = findByEmail(currentEmail);
        String normalizedEmail = normalizeEmail(request.email());
        if (!user.getEmail().equalsIgnoreCase(normalizedEmail)) {
            if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
                throw new ConflictException("Email already registered");
            }
            user.setEmail(normalizedEmail);
        }
        user.setName(request.name().trim());
        return toUserResponse(userRepository.save(user));
    }

    @Transactional
    public void changePassword(String email, PasswordChangeRequest request) {
        User user = findByEmail(email);
        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Current password is incorrect");
        }
        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        userRepository.save(user);
    }

    @Transactional
    public UserResponse registerUser(UserRegistrationRequest request) {

        String normalizedEmail = normalizeEmail(request.getEmail());
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new ConflictException("Email already registered");
        }

        User user = new User();

        user.setName(request.getName().trim());
        user.setEmail(normalizedEmail);
        user.setPasswordHash(
                passwordEncoder.encode(request.getPassword())
        );

        User savedUser = userRepository.save(user);

        return toUserResponse(savedUser);
    }

    private User findByEmail(String email) {
        return userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private UserResponse toUserResponse(User user) {
        return new UserResponse(user.getId(), user.getName(), user.getEmail());
    }
}