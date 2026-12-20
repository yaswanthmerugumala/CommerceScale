
package com.commercescale.notification.service;

import com.commercescale.notification.dto.NotificationClaim;
import com.commercescale.notification.entity.NotificationInbox;
import com.commercescale.notification.entity.NotificationStatus;
import com.commercescale.notification.repository.NotificationInboxRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class NotificationProcessorTest {

    @Mock
    private NotificationInboxRepository inboxRepository;

    @Mock
    private NotificationClaimService claimService;

    @Mock
    private EmailProvider emailProvider;

    @Mock
    private NotificationInbox inbox;

    private NotificationProcessor processor;
    private ObjectNode payload;

    private UUID eventId;
    private UUID claimToken;
    private NotificationClaim claim;

    @BeforeEach
    void setUp() {
        processor = new NotificationProcessor(
                inboxRepository,
                claimService,
                emailProvider
        );

        eventId = UUID.randomUUID();
        claimToken = UUID.randomUUID();
        claim = new NotificationClaim(eventId, claimToken);

        payload = new ObjectMapper().createObjectNode()
                .put("email", "customer@example.com")
                .put("orderId", "12345");

        lenient().when(inboxRepository.findByEventId(eventId))
                .thenReturn(Optional.of(inbox));

        lenient().when(inbox.getEventId())
                .thenReturn(eventId);

        lenient().when(inbox.getStatus())
                .thenReturn(NotificationStatus.PROCESSING);

        lenient().when(inbox.getClaimToken())
                .thenReturn(claimToken);

        lenient().when(inbox.getLockedUntil())
                .thenReturn(Instant.now().plusSeconds(60));

        lenient().when(inbox.getPayload())
                .thenReturn(payload);

        lenient().when(inbox.getEventType())
                .thenReturn("ORDER_CREATED");

        lenient().when(inbox.getAttempts())
                .thenReturn(0);

        lenient().when(claimService.isClaimValid(eventId, claimToken))
                .thenReturn(true);

        lenient().when(claimService.acknowledge(eventId, claimToken))
                .thenReturn(true);
    }

    @Test
    void orderCreatedShouldSendEmailAndAcknowledge() {
        processor.processClaim(claim);

        verify(emailProvider).send(
                eventId,
                "customer@example.com",
                "Order received",
                "Your order 12345 has been received."
        );

        verify(claimService).acknowledge(eventId, claimToken);
        verify(claimService, never()).recordFailure(
                any(), any(), anyString(), any(Duration.class), anyInt()
        );
    }

    @Test
    void paymentSucceededShouldSendEmailAndAcknowledge() {
        when(inbox.getEventType()).thenReturn("PAYMENT_SUCCEEDED");

        processor.processClaim(claim);

        verify(emailProvider).send(
                eventId,
                "customer@example.com",
                "Payment successful",
                "Payment for order 12345 was successful."
        );

        verify(claimService).acknowledge(eventId, claimToken);
    }

    @Test
    void paymentFailedShouldSendEmailAndAcknowledge() {
        when(inbox.getEventType()).thenReturn("PAYMENT_FAILED");

        processor.processClaim(claim);

        verify(emailProvider).send(
                eventId,
                "customer@example.com",
                "Payment failed",
                "Payment for order 12345 failed."
        );

        verify(claimService).acknowledge(eventId, claimToken);
    }

    @Test
    void providerFailureShouldScheduleRetry() {
        doThrow(new RuntimeException("Email provider unavailable"))
                .when(emailProvider)
                .send(
                        any(UUID.class),
                        anyString(),
                        anyString(),
                        anyString()
                );

        processor.processClaim(claim);

        verify(claimService).recordFailure(
                eq(eventId),
                eq(claimToken),
                eq("Email provider unavailable"),
                any(Duration.class),
                eq(5)
        );

        verify(claimService, never()).acknowledge(any(), any());
    }

    @Test
    void missingEmailShouldScheduleRetry() {
        payload.remove("email");

        processor.processClaim(claim);

        verify(emailProvider, never()).send(
                any(UUID.class),
                anyString(),
                anyString(),
                anyString()
        );

        verify(claimService).recordFailure(
                eq(eventId),
                eq(claimToken),
                contains("email"),
                any(Duration.class),
                eq(5)
        );
    }

    @Test
    void unsupportedEventTypeShouldScheduleRetry() {
        when(inbox.getEventType()).thenReturn("UNKNOWN_EVENT");

        processor.processClaim(claim);

        verify(emailProvider, never()).send(
                any(UUID.class),
                anyString(),
                anyString(),
                anyString()
        );

        verify(claimService).recordFailure(
                eq(eventId),
                eq(claimToken),
                contains("Unsupported notification event type"),
                any(Duration.class),
                eq(5)
        );
    }

    @Test
    void staleClaimTokenShouldNotProcessNotification() {
        when(inbox.getClaimToken()).thenReturn(UUID.randomUUID());

        processor.processClaim(claim);

        verify(emailProvider, never()).send(
                any(UUID.class),
                anyString(),
                anyString(),
                anyString()
        );

        verify(claimService, never()).isClaimValid(any(), any());
        verify(claimService, never()).acknowledge(any(), any());
        verify(claimService, never()).recordFailure(
                any(), any(), anyString(), any(), anyInt()
        );
    }

    @Test
    void expiredLeaseShouldNotProcessNotification() {
        when(claimService.isClaimValid(eventId, claimToken))
                .thenReturn(false);

        processor.processClaim(claim);

        verify(emailProvider, never()).send(
                any(UUID.class),
                anyString(),
                anyString(),
                anyString()
        );

        verify(claimService).isClaimValid(eventId, claimToken);
        verify(claimService, never()).acknowledge(any(), any());
        verify(claimService, never()).recordFailure(
                any(), any(), anyString(), any(), anyInt()
        );
    }

    @Test
    void failedAcknowledgementShouldNotScheduleFailureRetry() {
        when(claimService.acknowledge(eventId, claimToken))
                .thenReturn(false);

        processor.processClaim(claim);

        verify(emailProvider).send(
                eq(eventId),
                anyString(),
                anyString(),
                anyString()
        );

        verify(claimService).acknowledge(eventId, claimToken);

        verify(claimService, never()).recordFailure(
                any(), any(), anyString(), any(), anyInt()
        );
    }

    @Test
    void duplicateEmailDeliveryShouldStillAcknowledge() {
        when(emailProvider.send(
                any(UUID.class),
                anyString(),
                anyString(),
                anyString()
        )).thenReturn(false);

        processor.processClaim(claim);

        verify(emailProvider).send(
                eq(eventId),
                anyString(),
                anyString(),
                anyString()
        );

        verify(claimService).acknowledge(eventId, claimToken);

        verify(claimService, never()).recordFailure(
                any(), any(), anyString(), any(), anyInt()
        );
    }
}
