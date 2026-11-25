
package com.commercescale.notification.controller;

import com.commercescale.notification.dto.FailedNotificationResponse;
import com.commercescale.notification.service.NotificationAdminService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class NotificationAdminControllerTest {

    @Mock
    private NotificationAdminService notificationAdminService;

    @InjectMocks
    private NotificationAdminController notificationAdminController;

    private MockMvc mockMvc;

    private Authentication authentication;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(notificationAdminController)
                .build();

        authentication = new UsernamePasswordAuthenticationToken(
                "admin",
                "password"
        );
    }

    @Test
    void shouldReturnFailedNotifications() throws Exception {

        UUID eventId = UUID.randomUUID();

        FailedNotificationResponse response =
                new FailedNotificationResponse(
                        eventId,
                        "PAYMENT_FAILED",
                        "ORDER",
                        100L,
                        5,
                        "Payment notification failed",
                        Instant.now()
                );

        Page<FailedNotificationResponse> page =
                new PageImpl<>(
                        List.of(response),
                        PageRequest.of(0, 20),
                        1
                );

        when(notificationAdminService.getFailedNotifications(0, 20))
                .thenReturn(page);

        mockMvc.perform(get("/api/v1/admin/notifications/failed"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].eventId")
                        .value(eventId.toString()))
                .andExpect(jsonPath("$.content[0].attempts").value(5));

        verify(notificationAdminService)
                .getFailedNotifications(0, 20);
    }

    @Test
    void shouldSupportPaginationParameters() throws Exception {

        when(notificationAdminService.getFailedNotifications(1, 10))
                .thenReturn(Page.empty(PageRequest.of(1, 10)));

        mockMvc.perform(get("/api/v1/admin/notifications/failed")
                        .param("page", "1")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray())
                .andExpect(jsonPath("$.number").value(1))
                .andExpect(jsonPath("$.size").value(10));

        verify(notificationAdminService)
                .getFailedNotifications(1, 10);
    }

    @Test
    void shouldReturnSuccessWhenNotificationIsRetried() throws Exception {

        UUID eventId = UUID.randomUUID();

        when(notificationAdminService.retryFailedNotification(
                eventId,
                authentication
        )).thenReturn(true);

        mockMvc.perform(post(
                        "/api/v1/admin/notifications/{eventId}/retry",
                        eventId
                )
                        .principal(authentication))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message")
                        .value("Notification queued for retry"));

        verify(notificationAdminService)
                .retryFailedNotification(eventId, authentication);
    }

    @Test
    void shouldReturnConflictWhenNotificationCannotBeRetried()
            throws Exception {

        UUID eventId = UUID.randomUUID();

        when(notificationAdminService.retryFailedNotification(
                eventId,
                authentication
        )).thenReturn(false);

        mockMvc.perform(post(
                        "/api/v1/admin/notifications/{eventId}/retry",
                        eventId
                )
                        .principal(authentication))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("Notification does not exist or is not in FAILED status"));

        verify(notificationAdminService)
                .retryFailedNotification(eventId, authentication);
    }

    @Test
    void shouldPassCorrectEventIdAndAuthenticationToService() {

        UUID eventId = UUID.randomUUID();

        when(notificationAdminService.retryFailedNotification(
                eventId,
                authentication
        )).thenReturn(true);

        boolean result =
                notificationAdminController.retryFailedNotification(
                        eventId,
                        authentication
                ).getStatusCode() == HttpStatus.OK;

        assertTrue(result);

        verify(notificationAdminService, times(1))
                .retryFailedNotification(eventId, authentication);
    }
}
