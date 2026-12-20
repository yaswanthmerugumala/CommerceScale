
package com.commercescale.identity.security;

import com.commercescale.identity.entity.User;
import com.commercescale.identity.entity.UserStatus;
import com.commercescale.identity.repository.UserRepository;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class DatabaseUserJwtAuthenticationConverter
        implements Converter<Jwt, AbstractAuthenticationToken> {

    private final UserRepository userRepository;

    public DatabaseUserJwtAuthenticationConverter(
            UserRepository userRepository
    ) {
        this.userRepository = userRepository;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {

        String subject = jwt.getSubject();

        if (subject == null || subject.isBlank()) {
            throw new InvalidBearerTokenException("Invalid access token");
        }

        Long userId;

        try {
            userId = Long.valueOf(subject);
        } catch (NumberFormatException exception) {
            throw new InvalidBearerTokenException("Invalid access token");
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() ->
                        new InvalidBearerTokenException("Invalid access token")
                );

        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new InvalidBearerTokenException("Invalid access token");
        }

        return new JwtAuthenticationToken(
                jwt,
                List.of(
                        new SimpleGrantedAuthority(
                                "ROLE_" + user.getRole().name()
                        )
                ),
                user.getEmail()
        );
    }
}
