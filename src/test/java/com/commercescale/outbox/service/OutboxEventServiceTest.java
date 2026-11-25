
package com.commercescale.outbox.service;

import com.commercescale.outbox.entity.OutboxEvent;
import com.commercescale.outbox.repository.OutboxEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxEventServiceTest {

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @InjectMocks
    private OutboxEventService outboxEventService;

    private ObjectMapper objectMapper;

    private JsonNode payload;

    @BeforeEach
    void setUp() throws Exception {
        objectMapper = new ObjectMapper();
        payload = objectMapper.readTree("""
                {
                    "orderId": 1001,
                    "status": "PENDING_PAYMENT"
                }
                """);
    }

    @Test
    void shouldPersistValidEvent() {
        when(outboxEventRepository.save(any(OutboxEvent.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        OutboxEvent result = outboxEventService.recordEvent(
                "ORDER",
                1001L,
                "ORDER_CREATED",
                payload
        );

        assertNotNull(result);
        assertNotNull(result.getId());
        assertEquals("ORDER", result.getAggregateType());
        assertEquals(1001L, result.getAggregateId());
        assertEquals("ORDER_CREATED", result.getEventType());
        assertEquals(payload, result.getPayload());
        assertEquals(0, result.getAttempts());
        assertNull(result.getPublishedAt());

        verify(outboxEventRepository).save(any(OutboxEvent.class));
    }

    @Test
    void shouldRejectBlankAggregateType() {
        assertThrows(
                IllegalArgumentException.class,
                () -> outboxEventService.recordEvent(
                        " ",
                        1001L,
                        "ORDER_CREATED",
                        payload
                )
        );

        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void shouldRejectNullAggregateType() {
        assertThrows(
                IllegalArgumentException.class,
                () -> outboxEventService.recordEvent(
                        null,
                        1001L,
                        "ORDER_CREATED",
                        payload
                )
        );

        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void shouldRejectNullAggregateId() {
        assertThrows(
                IllegalArgumentException.class,
                () -> outboxEventService.recordEvent(
                        "ORDER",
                        null,
                        "ORDER_CREATED",
                        payload
                )
        );

        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void shouldRejectNonPositiveAggregateId() {
        assertThrows(
                IllegalArgumentException.class,
                () -> outboxEventService.recordEvent(
                        "ORDER",
                        0L,
                        "ORDER_CREATED",
                        payload
                )
        );

        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void shouldRejectBlankEventType() {
        assertThrows(
                IllegalArgumentException.class,
                () -> outboxEventService.recordEvent(
                        "ORDER",
                        1001L,
                        " ",
                        payload
                )
        );

        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void shouldRejectNullEventType() {
        assertThrows(
                IllegalArgumentException.class,
                () -> outboxEventService.recordEvent(
                        "ORDER",
                        1001L,
                        null,
                        payload
                )
        );

        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void shouldRejectNullPayload() {
        assertThrows(
                IllegalArgumentException.class,
                () -> outboxEventService.recordEvent(
                        "ORDER",
                        1001L,
                        "ORDER_CREATED",
                        null
                )
        );

        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void shouldRejectJsonNullPayload() throws Exception {
        JsonNode jsonNull = objectMapper.readTree("null");

        assertThrows(
                IllegalArgumentException.class,
                () -> outboxEventService.recordEvent(
                        "ORDER",
                        1001L,
                        "ORDER_CREATED",
                        jsonNull
                )
        );

        verifyNoInteractions(outboxEventRepository);
    }
}
