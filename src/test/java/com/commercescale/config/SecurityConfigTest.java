
package com.commercescale.config;

import com.commercescale.identity.entity.User;
import com.commercescale.identity.service.RegistrationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SecurityConfigTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RegistrationService registrationService;

    @Test
    void shouldAllowPublicRegistrationEndpoint() throws Exception {

        when(registrationService.register(any()))
                .thenReturn(new User("security@example.com", "hashed-password"));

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
    void shouldRejectUnauthenticatedRequestsToPrivateEndpoints() throws Exception {

        mockMvc.perform(get("/api/v1/private"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldAllowHealthEndpoint() throws Exception {

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }
}
