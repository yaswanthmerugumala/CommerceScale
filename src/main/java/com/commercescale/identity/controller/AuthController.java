
package com.commercescale.identity.controller;

import com.commercescale.identity.dto.LoginRequest;
import com.commercescale.identity.dto.RefreshRequest;
import com.commercescale.identity.dto.RegisterRequest;
import com.commercescale.identity.entity.User;
import com.commercescale.identity.service.CurrentUserService;
import com.commercescale.identity.service.LoginService;
import com.commercescale.identity.service.RefreshTokenService;
import com.commercescale.identity.service.RegistrationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final RegistrationService registrationService;
    private final LoginService loginService;
    private final CurrentUserService currentUserService;
    private final RefreshTokenService refreshTokenService;

    public AuthController(
            RegistrationService registrationService,
            LoginService loginService,
            CurrentUserService currentUserService,
            RefreshTokenService refreshTokenService
    ) {
        this.registrationService = registrationService;
        this.loginService = loginService;
        this.currentUserService = currentUserService;
        this.refreshTokenService = refreshTokenService;
    }

    @PostMapping("/register")
    public ResponseEntity<RegisterResponse> register(
            @Valid @RequestBody RegisterRequest request
    ) {
        User user = registrationService.register(request);

        RegisterResponse response = new RegisterResponse(
                user.getId(),
                user.getEmail(),
                user.getCreatedAt()
        );

        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/login")
    public ResponseEntity<LoginService.LoginResponse> login(
            @Valid @RequestBody LoginRequest request
    ) {
        LoginService.LoginResponse response = loginService.login(request);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/refresh")
    public ResponseEntity<LoginService.RefreshResponse> refresh(
            @Valid @RequestBody RefreshRequest request
    ) {
        LoginService.RefreshResponse response =
                loginService.refresh(request.refreshToken());

        return ResponseEntity.ok(response);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @Valid @RequestBody RefreshRequest request,
            Authentication authentication
    ) {
        Long userId = currentUserService
                .getCurrentUser(authentication)
                .id();

        refreshTokenService.revokeRefreshToken(
                request.refreshToken(),
                userId
        );

        return ResponseEntity.noContent().build();
    }

    @PostMapping("/logout-all")
    public ResponseEntity<Void> logoutAll(
            Authentication authentication
    ) {
        Long userId = currentUserService
                .getCurrentUser(authentication)
                .id();

        refreshTokenService.revokeAllRefreshTokens(userId);

        return ResponseEntity.noContent().build();
    }

    public record RegisterResponse(
            Long id,
            String email,
            Instant createdAt
    ) {
    }
}
