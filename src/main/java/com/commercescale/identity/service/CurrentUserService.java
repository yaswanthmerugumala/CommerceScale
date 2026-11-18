package com.commercescale.identity.service;

import com.commercescale.identity.dto.CurrentUserResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

@Service
public class CurrentUserService {

    public CurrentUserResponse getCurrentUser(Authentication authentication) {
        Jwt jwt = (Jwt) authentication.getPrincipal();

        Long userId = Long.valueOf(jwt.getSubject());
        String email = jwt.getClaimAsString("email");

        return new CurrentUserResponse(userId, email);
    }
}