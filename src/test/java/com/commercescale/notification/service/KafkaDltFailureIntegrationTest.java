
package com.commercescale.notification.service;

import com.commercescale.notification.dto.CommerceEvent;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

@SpringBootTest(properties = {
        "app.outbox.publisher.enabled=false",
        "app.notification.processor.enabled=false",
        "spring.kafka.consumer.enable-auto-commit=false"
})
@Testcontainers
class KafkaDltFailureIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:17")
                    .withDatabaseName("commercescale_dlt_test")
                    .withUsername("test_user")
                    .withPassword("test_password");

    @Container
    static final KafkaContainer KAFKA =
            new KafkaContainer(
                    DockerImageName.parse("apache/kafka:3.9.1")
            );

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {

        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);

        registry.add(
                "spring.kafka.bootstrap-servers",
                KAFKA::getBootstrapServers
        );

        registry.add(
                "app.jwt.secret",
                () -> java.util.Base64.getEncoder().encodeToString(
                        "01234567890123456789012345678901"
                                .getBytes(StandardCharsets.UTF_8)
                )
        );
    }

    @MockitoBean
    private NotificationService notificationService;

    @MockitoBean
    private KafkaTemplate<String, String> kafkaTemplate;

    @Test
    void shouldRedeliverOriginalRecordWhenDltPublishingFails()
            throws Exception {

        CompletableFuture<SendResult<String, String>> failedSend =
                new CompletableFuture<>();

        failedSend.completeExceptionally(
                new RuntimeException("Simulated DLT publishing failure")
        );

        doReturn(failedSend)
                .when(kafkaTemplate)
                .send(any(ProducerRecord.class));

        doThrow(new IllegalStateException(
                "Simulated notification processing failure"
        )).when(notificationService)
                .registerEvent(any(CommerceEvent.class));

        Properties producerProperties = new Properties();

        producerProperties.put(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
                KAFKA.getBootstrapServers()
        );

        producerProperties.put(
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,
                StringSerializer.class.getName()
        );

        producerProperties.put(
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,
                StringSerializer.class.getName()
        );

        String eventId = UUID.randomUUID().toString();

        String message = """
                {
                    "eventId": "%s",
                    "eventType": "ORDER_CREATED",
                    "aggregateType": "ORDER",
                    "aggregateId": 4001,
                    "payload": {
                        "orderId": "4001",
                        "email": "customer@example.com"
                    }
                }
                """.formatted(eventId);

        try (KafkaProducer<String, String> producer =
                     new KafkaProducer<>(producerProperties)) {

            producer.send(
                    new ProducerRecord<>(
                            "commerce.events",
                            "ORDER:4001",
                            message
                    )
            ).get(10, TimeUnit.SECONDS);
        }

        verify(
                notificationService,
                timeout(30000).atLeast(4)
        ).registerEvent(any(CommerceEvent.class));

        verify(
                kafkaTemplate,
                timeout(30000).atLeastOnce()
        ).send(any(ProducerRecord.class));
    }
}
