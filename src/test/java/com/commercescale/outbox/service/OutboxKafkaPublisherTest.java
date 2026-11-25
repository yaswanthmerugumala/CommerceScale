
package com.commercescale.outbox.service;

import com.commercescale.outbox.dto.OutboxEventClaim;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxKafkaPublisherTest {

    @Mock
    private OutboxEventClaimService claimService;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private ObjectMapper objectMapper;

    private OutboxKafkaPublisher publisher;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        publisher = new OutboxKafkaPublisher(
                claimService,
                kafkaTemplate,
                objectMapper
        );
    }

    @Test
    void shouldPublishEventEnvelopeAndAcknowledgeIt() throws Exception {

        UUID eventId = UUID.randomUUID();
        UUID claimToken = UUID.randomUUID();

        String payload = """
                {"orderId":100,"status":"PENDING_PAYMENT"}
                """;

        OutboxEventClaim event = new OutboxEventClaim(
                eventId,
                "ORDER",
                100L,
                "ORDER_CREATED",
                payload,
                claimToken
        );

        when(claimService.claimBatch(
                anyString(),
                eq(10),
                eq(Duration.ofMinutes(3))
        )).thenReturn(List.of(event));

        when(kafkaTemplate.send(
                eq("commerce.events"),
                eq("ORDER:100"),
                anyString()
        )).thenReturn(CompletableFuture.completedFuture(null));

        publisher.publishPendingEvents();

        var messageCaptor =
                org.mockito.ArgumentCaptor.forClass(String.class);

        verify(kafkaTemplate).send(
                eq("commerce.events"),
                eq("ORDER:100"),
                messageCaptor.capture()
        );

        JsonNode envelope = objectMapper.readTree(
                messageCaptor.getValue()
        );

        assertEquals(eventId.toString(),
                envelope.get("eventId").asString());

        assertEquals("ORDER_CREATED",
                envelope.get("eventType").asString());

        assertEquals("ORDER",
                envelope.get("aggregateType").asString());

        assertEquals(100L,
                envelope.get("aggregateId").asLong());

        assertEquals(100L,
                envelope.get("payload").get("orderId").asLong());

        assertEquals("PENDING_PAYMENT",
                envelope.get("payload").get("status").asString());

        verify(claimService).acknowledge(eventId, claimToken);

        verify(claimService, never()).recordFailure(
                any(), any(), anyString(), any()
        );
    }

    @Test
    void shouldRecordFailureWhenKafkaSendFails() {

        UUID eventId = UUID.randomUUID();
        UUID claimToken = UUID.randomUUID();

        OutboxEventClaim event = new OutboxEventClaim(
                eventId,
                "PAYMENT",
                200L,
                "PAYMENT_SUCCEEDED",
                "{\"paymentId\":200}",
                claimToken
        );

        when(claimService.claimBatch(
                anyString(),
                eq(10),
                eq(Duration.ofMinutes(3))
        )).thenReturn(List.of(event));

        when(kafkaTemplate.send(
                eq("commerce.events"),
                eq("PAYMENT:200"),
                anyString()
        )).thenReturn(
                CompletableFuture.failedFuture(
                        new RuntimeException("Kafka unavailable")
                )
        );

        publisher.publishPendingEvents();

        verify(claimService).recordFailure(
                eq(eventId),
                eq(claimToken),
                contains("Kafka unavailable"),
                eq(Duration.ofSeconds(5))
        );

        verify(claimService, never()).acknowledge(
                any(), any()
        );
    }

    @Test
    void shouldNotPublishWhenNoEventsAreAvailable() {

        when(claimService.claimBatch(
                anyString(),
                eq(10),
                eq(Duration.ofMinutes(3))
        )).thenReturn(List.of());

        publisher.publishPendingEvents();

        verifyNoInteractions(kafkaTemplate);
    }
}
