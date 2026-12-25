
package com.commercescale.notification.service;

import com.commercescale.notification.dto.NotificationClaim;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationProcessorSchedulerTest {

    @Mock
    private NotificationClaimService claimService;

    @Mock
    private NotificationProcessor processor;

    private NotificationProcessorScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new NotificationProcessorScheduler(
                claimService,
                processor,
                1,
                180000
        );
    }

    @Test
    void shouldClaimUsingConfiguredBatchSizeAndLeaseDuration() {
        NotificationClaim claim = new NotificationClaim(
                UUID.randomUUID(),
                UUID.randomUUID()
        );

        when(claimService.claimBatch(
                anyString(),
                eq(1),
                eq(Duration.ofMillis(180000))
        )).thenReturn(List.of(claim));

        scheduler.processPendingNotifications();

        verify(claimService).claimBatch(
                anyString(),
                eq(1),
                eq(Duration.ofMillis(180000))
        );
        verify(processor).processClaim(claim);
    }

    @Test
    void shouldContinueProcessingRemainingClaimsWhenOneFails() {
        NotificationClaim firstClaim = new NotificationClaim(
                UUID.randomUUID(),
                UUID.randomUUID()
        );

        NotificationClaim secondClaim = new NotificationClaim(
                UUID.randomUUID(),
                UUID.randomUUID()
        );

        when(claimService.claimBatch(
                anyString(),
                eq(1),
                eq(Duration.ofMillis(180000))
        )).thenReturn(List.of(firstClaim, secondClaim));

        doThrow(new RuntimeException("Simulated processing failure"))
                .when(processor)
                .processClaim(firstClaim);

        scheduler.processPendingNotifications();

        verify(processor).processClaim(firstClaim);
        verify(processor).processClaim(secondClaim);
    }

    @Test
    void shouldHandleClaimServiceFailure() {
        when(claimService.claimBatch(
                anyString(),
                eq(1),
                eq(Duration.ofMillis(180000))
        )).thenThrow(new RuntimeException("Simulated database failure"));

        scheduler.processPendingNotifications();

        verify(claimService).claimBatch(
                anyString(),
                eq(1),
                eq(Duration.ofMillis(180000))
        );
        verifyNoMoreInteractions(processor);
    }
}
