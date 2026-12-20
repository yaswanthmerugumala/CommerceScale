
package com.commercescale.config;

import com.commercescale.AbstractPostgresIntegrationTest;
import com.commercescale.identity.entity.User;
import com.commercescale.identity.entity.UserRole;
import com.commercescale.identity.entity.UserStatus;
import com.commercescale.identity.repository.UserRepository;
import com.commercescale.identity.security.JwtService;
import com.commercescale.identity.service.LoginService;
import com.commercescale.identity.service.RegistrationService;
import com.commercescale.notification.service.NotificationAdminService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.Page;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SecurityConfigTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private RegistrationService registrationService;

    @MockitoBean
    private LoginService loginService;

    @MockitoBean
    private NotificationAdminService notificationAdminService;

    @Test
    void shouldAllowPublicRegistrationEndpoint() throws Exception {

        when(registrationService.register(any()))
                .thenReturn(new User(
                        "security@example.com",
                        "hashed-password"
                ));

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "email": "security@example.com",
                                    "password": "SecurePass123"
                                }
                                """))
                .andExpect(status().isCreated());
    }

    @Test
    void shouldAllowPublicLoginEndpoint() throws Exception {

        when(loginService.login(any()))
                .thenReturn(new LoginService.LoginResponse(
                        "test-access-token",
                        "test-refresh-token",
                        "Bearer",
                        900,
                        Instant.parse("2026-12-20T00:00:00Z")
                ));

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "email": "security@example.com",
                                    "password": "SecurePass123"
                                }
                                """))
                .andExpect(status().isOk());
    }

    @Test
    void shouldAllowPublicRefreshEndpoint() throws Exception {

        when(loginService.refresh(any()))
                .thenReturn(new LoginService.RefreshResponse(
                        "new-access-token",
                        "new-refresh-token",
                        "Bearer",
                        900,
                        Instant.parse("2026-12-20T00:00:00Z")
                ));

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "refreshToken": "valid-refresh-token"
                                }
                                """))
                .andExpect(status().isOk());
    }

    @Test
    void shouldRejectSixthLoginRequestFromSameIp() throws Exception {

        when(loginService.login(any()))
                .thenReturn(new LoginService.LoginResponse(
                        "test-access-token",
                        "test-refresh-token",
                        "Bearer",
                        900,
                        Instant.parse("2026-12-20T00:00:00Z")
                ));

        String loginRequest = """
                {
                    "email": "security@example.com",
                    "password": "SecurePass123"
                }
                """;

        String testIp = "198.51.100.25";

        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/api/v1/auth/login")
                            .with(request -> {
                                request.setRemoteAddr(testIp);
                                return request;
                            })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(loginRequest))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(post("/api/v1/auth/login")
                        .with(request -> {
                            request.setRemoteAddr(testIp);
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginRequest))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
    }

    @Test
    void shouldRejectUnauthenticatedRequestsToPrivateEndpoints()
            throws Exception {

        mockMvc.perform(get("/api/v1/private"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldRejectUnauthenticatedIndividualLogout()
            throws Exception {

        mockMvc.perform(post("/api/v1/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "refreshToken": "test-refresh-token"
                                }
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldRejectUnauthenticatedLogoutAll()
            throws Exception {

        mockMvc.perform(post("/api/v1/auth/logout-all"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldRejectMalformedBearerToken() throws Exception {

        mockMvc.perform(post("/api/v1/auth/logout-all")
                        .header("Authorization", "Bearer invalid-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldAllowHealthEndpoint() throws Exception {

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }

    @Test
    void shouldRejectUnauthenticatedAdminRequests()
            throws Exception {

        mockMvc.perform(get("/api/v1/admin/notifications/failed"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldRejectCustomerAccessToAdminEndpoints()
            throws Exception {

        User customer = createUser(
                UserRole.CUSTOMER,
                UserStatus.ACTIVE
        );

        // The JWT claim says ADMIN, but the database says CUSTOMER.
        String customerToken = jwtService.generateAccessToken(
                customer.getId(),
                customer.getEmail(),
                UserRole.ADMIN
        );

        mockMvc.perform(get("/api/v1/admin/notifications/failed")
                        .header(
                                "Authorization",
                                "Bearer " + customerToken
                        ))
                .andExpect(status().isForbidden());
    }

    @Test
    void shouldAllowAdminAccessToAdminEndpoints()
            throws Exception {

        User admin = createUser(
                UserRole.ADMIN,
                UserStatus.ACTIVE
        );

        // The JWT claim says CUSTOMER, but the database says ADMIN.
        String adminToken = jwtService.generateAccessToken(
                admin.getId(),
                admin.getEmail(),
                UserRole.CUSTOMER
        );

        when(notificationAdminService.getFailedNotifications(0, 20))
                .thenReturn(Page.empty());

        mockMvc.perform(get("/api/v1/admin/notifications/failed")
                        .header(
                                "Authorization",
                                "Bearer " + adminToken
                        ))
                .andExpect(status().isOk());
    }

    @Test
    void shouldRejectSuspendedUserAccess()
            throws Exception {

        User suspendedUser = createUser(
                UserRole.CUSTOMER,
                UserStatus.SUSPENDED
        );

        String token = jwtService.generateAccessToken(
                suspendedUser.getId(),
                suspendedUser.getEmail(),
                UserRole.CUSTOMER
        );

        mockMvc.perform(get("/api/v1/admin/notifications/failed")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldRejectDisabledUserAccess()
            throws Exception {

        User disabledUser = createUser(
                UserRole.ADMIN,
                UserStatus.DISABLED
        );

        String token = jwtService.generateAccessToken(
                disabledUser.getId(),
                disabledUser.getEmail(),
                UserRole.ADMIN
        );

        mockMvc.perform(get("/api/v1/admin/notifications/failed")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldNotAllowForwardedHeaderToBypassRateLimit()
            throws Exception {

        when(loginService.login(any()))
                .thenReturn(new LoginService.LoginResponse(
                        "test-access-token",
                        "test-refresh-token",
                        "Bearer",
                        900,
                        Instant.parse("2026-12-20T00:00:00Z")
                ));

        String loginRequest = """
                {
                    "email": "security@example.com",
                    "password": "SecurePass123"
                }
                """;

        String actualIp = "198.51.100.75";

        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/api/v1/auth/login")
                            .with(request -> {
                                request.setRemoteAddr(actualIp);
                                return request;
                            })
                            .header("X-Forwarded-For", "203.0.113." + (i + 1))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(loginRequest))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(post("/api/v1/auth/login")
                        .with(request -> {
                            request.setRemoteAddr(actualIp);
                            return request;
                        })
                        .header("X-Forwarded-For", "203.0.113.99")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginRequest))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
    }

    private User createUser(UserRole role, UserStatus status) {

        String email = "security-" + UUID.randomUUID() + "@example.com";

        User user = userRepository.saveAndFlush(
                new User(email, "test-password-hash")
        );

        jdbcTemplate.update(
                """
                UPDATE app_users
                SET role = ?, status = ?
                WHERE id = ?
                """,
                role.name(),
                status.name(),
                user.getId()
        );

        return user;
    }
}
