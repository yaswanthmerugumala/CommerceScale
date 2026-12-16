
package com.commercescale.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtException;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JwtConfigTest {

    private static final String TEST_SECRET =
            Base64.getEncoder().encodeToString(
                    "test-only-secret-key-32-bytes!!!"
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8)
            );

    private JwtEncoder encoder;
    private JwtDecoder decoder;

    @BeforeEach
    void setUp() {
        JwtConfig jwtConfig = new JwtConfig();

        SecretKey secretKey = jwtConfig.jwtSecretKey(TEST_SECRET);

        encoder = jwtConfig.jwtEncoder(secretKey);
        decoder = jwtConfig.jwtDecoder(secretKey);
    }

    @Test
    void shouldAcceptTokenWithCorrectIssuer() {
        String token = generateToken(
                "commercescale",
                Instant.now().plusSeconds(900)
        );

        assertDoesNotThrow(() -> decoder.decode(token));
    }

    @Test
    void shouldRejectTokenWithIncorrectIssuer() {
        String token = generateToken(
                "untrusted-issuer",
                Instant.now().plusSeconds(900)
        );

        assertThrows(
                JwtException.class,
                () -> decoder.decode(token)
        );
    }

    @Test
    void shouldRejectExpiredToken() {
        String token = generateToken(
                "commercescale",
                Instant.now().minusSeconds(60)
        );

        assertThrows(
                JwtException.class,
                () -> decoder.decode(token)
        );
    }

    private String generateToken(
            String issuer,
            Instant expiration
    ) {
        Instant now = Instant.now();

        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .issuedAt(now.minusSeconds(120))
                .expiresAt(expiration)
                .subject("100")
                .claim("email", "test@example.com")
                .claim("role", "CUSTOMER")
                .build();

        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();

        return encoder.encode(
                JwtEncoderParameters.from(header, claims)
        ).getTokenValue();
    }
}
