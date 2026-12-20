
package com.commercescale.identity.service;

import com.commercescale.identity.dto.LoginRequest;
import com.commercescale.identity.entity.User;
import com.commercescale.identity.entity.UserStatus;
import com.commercescale.identity.repository.UserRepository;
import com.commercescale.identity.security.JwtService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Locale;

@Service
public class LoginService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;

    public LoginService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            RefreshTokenService refreshTokenService
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.refreshTokenService = refreshTokenService;
    }

    @Transactional
    public LoginResponse login(LoginRequest request) {

        String normalizedEmail = request.email()
                .trim()
                .toLowerCase(Locale.ROOT);

        User user = userRepository.findByEmailForUpdate(normalizedEmail)
                .orElseThrow(InvalidCredentialsException::new);

        if (!passwordEncoder.matches(
                request.password(),
                user.getPasswordHash()
        )) {
            throw new InvalidCredentialsException();
        }

        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new InvalidCredentialsException();
        }

        String accessToken = jwtService.generateAccessToken(
                user.getId(),
                user.getEmail(),
                user.getRole()
        );

        RefreshTokenService.IssuedRefreshToken issuedRefreshToken =
                refreshTokenService.createRefreshToken(user);

        return new LoginResponse(
                accessToken,
                issuedRefreshToken.token(),
                "Bearer",
                jwtService.getAccessTokenExpirySeconds(),
                issuedRefreshToken.expiresAt()
        );
    }

    /*
     * Do not add @Transactional here.
     * RefreshTokenService must own the rotation transaction.
     */
    public RefreshResponse refresh(String rawRefreshToken) {

        RefreshTokenService.RotatedRefreshToken rotatedToken =
                refreshTokenService.rotateRefreshToken(rawRefreshToken);

        String accessToken = jwtService.generateAccessToken(
                rotatedToken.userId(),
                rotatedToken.email(),
                rotatedToken.role()
        );

        return new RefreshResponse(
                accessToken,
                rotatedToken.token(),
                "Bearer",
                jwtService.getAccessTokenExpirySeconds(),
                rotatedToken.expiresAt()
        );
    }

    public record LoginResponse(
            String accessToken,
            String refreshToken,
            String tokenType,
            long expiresIn,
            Instant refreshTokenExpiresAt
    ) {
    }

    public record RefreshResponse(
            String accessToken,
            String refreshToken,
            String tokenType,
            long expiresIn,
            Instant refreshTokenExpiresAt
    ) {
    }
}
