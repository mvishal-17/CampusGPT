package com.campusgpt.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import com.campusgpt.backend.dto.PasswordChangeRequest;
import com.campusgpt.backend.dto.ProfileUpdateRequest;
import com.campusgpt.backend.entity.User;
import com.campusgpt.backend.exception.ConflictException;
import com.campusgpt.backend.repository.UserRepository;

class UserServiceTest {

    private UserRepository userRepository;
    private UserService userService;
    private BCryptPasswordEncoder passwordEncoder;

    @BeforeEach
    void setUp() {
        userRepository = Mockito.mock(UserRepository.class);
        passwordEncoder = new BCryptPasswordEncoder();
        userService = new UserService(userRepository, passwordEncoder);
    }

    @Test
    void profileUpdateRejectsAnotherUsersEmail() {
        User user = user("owner@example.com", "hashed");
        when(userRepository.findByEmailIgnoreCase("owner@example.com")).thenReturn(Optional.of(user));
        when(userRepository.existsByEmailIgnoreCase("other@example.com")).thenReturn(true);

        assertThrows(ConflictException.class, () -> userService.updateProfile(
                "owner@example.com", new ProfileUpdateRequest("Owner", "other@example.com")));
    }

    @Test
    void passwordChangeStoresOnlyEncodedPassword() {
        User user = user("owner@example.com", passwordEncoder.encode("old-password"));
        when(userRepository.findByEmailIgnoreCase("owner@example.com")).thenReturn(Optional.of(user));
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

        userService.changePassword("owner@example.com",
                new PasswordChangeRequest("old-password", "new-password"));

        assertTrue(passwordEncoder.matches("new-password", user.getPasswordHash()));
        verify(userRepository).save(user);
    }

    private User user(String email, String passwordHash) {
        User user = new User();
        user.setName("Owner");
        user.setEmail(email);
        user.setPasswordHash(passwordHash);
        return user;
    }
}
