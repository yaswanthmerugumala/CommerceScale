
package com.commercescale.outbox.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxEventClaimServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    private OutboxEventClaimService claimService;

    @BeforeEach
    void setUp() {
        claimService = new OutboxEventClaimService(jdbcTemplate);
    }

    @Test
    void shouldRejectBlankPublisherId() {
        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.claimBatch(
                        " ",
                        10,
                        Duration.ofMinutes(1)
                )
        );

        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void shouldRejectPublisherIdLongerThan100Characters() {
        String publisherId = "a".repeat(101);

        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.claimBatch(
                        publisherId,
                        10,
                        Duration.ofMinutes(1)
                )
        );

        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void shouldRejectInvalidBatchSize() {
        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.claimBatch(
                        "publisher-1",
                        0,
                        Duration.ofMinutes(1)
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.claimBatch(
                        "publisher-1",
                        1001,
                        Duration.ofMinutes(1)
                )
        );

        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void shouldRejectInvalidLeaseDuration() {
        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.claimBatch(
                        "publisher-1",
                        10,
                        null
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.claimBatch(
                        "publisher-1",
                        10,
                        Duration.ZERO
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.claimBatch(
                        "publisher-1",
                        10,
                        Duration.ofMillis(-1)
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.claimBatch(
                        "publisher-1",
                        10,
                        Duration.ofNanos(1)
                )
        );

        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void shouldRejectAcknowledgementWithoutEventIdOrClaimToken() {
        UUID eventId = UUID.randomUUID();
        UUID claimToken = UUID.randomUUID();

        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.acknowledge(null, claimToken)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.acknowledge(eventId, null)
        );

        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void shouldRejectFailureWithoutEventIdOrClaimToken() {
        UUID eventId = UUID.randomUUID();
        UUID claimToken = UUID.randomUUID();

        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.recordFailure(
                        null,
                        claimToken,
                        "Broker unavailable",
                        Duration.ofMinutes(1)
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.recordFailure(
                        eventId,
                        null,
                        "Broker unavailable",
                        Duration.ofMinutes(1)
                )
        );

        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void shouldRejectBlankFailureReason() {
        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.recordFailure(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        " ",
                        Duration.ofMinutes(1)
                )
        );

        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void shouldRejectInvalidRetryDelay() {
        UUID eventId = UUID.randomUUID();
        UUID claimToken = UUID.randomUUID();

        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.recordFailure(
                        eventId,
                        claimToken,
                        "Broker unavailable",
                        null
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.recordFailure(
                        eventId,
                        claimToken,
                        "Broker unavailable",
                        Duration.ZERO
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> claimService.recordFailure(
                        eventId,
                        claimToken,
                        "Broker unavailable",
                        Duration.ofNanos(1)
                )
        );

        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void shouldRejectFailureFromExpiredOrStaleClaim() {
        UUID eventId = UUID.randomUUID();
        UUID claimToken = UUID.randomUUID();

        when(jdbcTemplate.update(
                anyString(),
                any(Object[].class)
        )).thenReturn(0);

        boolean result = claimService.recordFailure(
                eventId,
                claimToken,
                "Broker unavailable",
                Duration.ofMinutes(1)
        );

        assertFalse(result);
    }

    @Test
    void shouldTruncateFailureReasonTo2000Characters() {
        UUID eventId = UUID.randomUUID();
        UUID claimToken = UUID.randomUUID();

        when(jdbcTemplate.update(
                anyString(),
                any(Object[].class)
        )).thenReturn(1);

        String longError = "x".repeat(2500);

        assertTrue(
                claimService.recordFailure(
                        eventId,
                        claimToken,
                        longError,
                        Duration.ofMinutes(1)
                )
        );

        ArgumentCaptor<Object[]> arguments =
                ArgumentCaptor.forClass(Object[].class);

        verify(jdbcTemplate).update(
                anyString(),
                arguments.capture()
        );

        Object[] capturedArguments = arguments.getValue();

        assertEquals(2000, ((String) capturedArguments[0]).length());
        assertEquals(
                longError.substring(0, 2000),
                capturedArguments[0]
        );
    }
}
