package com.campusgpt.backend.controller;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import jakarta.validation.Valid;

import com.campusgpt.backend.dto.AccountDetailsResponse;
import com.campusgpt.backend.dto.PasswordChangeRequest;
import com.campusgpt.backend.dto.ProfileUpdateRequest;
import com.campusgpt.backend.dto.UserRegistrationRequest;
import com.campusgpt.backend.dto.UserResponse;
import com.campusgpt.backend.service.UserService;

@RestController
@RequestMapping("/api/users")
@Validated
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping("/me")
    public UserResponse getProfile(Authentication authentication) {
        return userService.getProfile(authentication.getName());
    }

    @GetMapping("/me/account")
    public AccountDetailsResponse getAccountDetails(Authentication authentication) {
        return userService.getAccountDetails(authentication.getName());
    }

    @PutMapping("/me")
    public UserResponse updateProfile(
            Authentication authentication, @Valid @RequestBody ProfileUpdateRequest request) {
        return userService.updateProfile(authentication.getName(), request);
    }

    @PutMapping("/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(
            Authentication authentication, @Valid @RequestBody PasswordChangeRequest request) {
        userService.changePassword(authentication.getName(), request);
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse registerUser(@Valid @RequestBody UserRegistrationRequest request) {
        return userService.registerUser(request);
    }
}