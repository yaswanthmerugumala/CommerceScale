
package com.commercescale.identity.controller;

import com.commercescale.identity.dto.LoginRequest;
import com.commercescale.identity.dto.RegisterRequest;
import com.commercescale.identity.entity.User;
import com.commercescale.identity.service.LoginService;
import com.commercescale.identity.service.RegistrationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final RegistrationService registrationService;
    private final LoginService loginService;

    public AuthController(
            RegistrationService registrationService,
            LoginService loginService
    ) {
        this.registrationService = registrationService;
        this.loginService = loginService;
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

    public record RegisterResponse(
            Long id,
            String email,
            Instant createdAt
    ) {
    }
}
