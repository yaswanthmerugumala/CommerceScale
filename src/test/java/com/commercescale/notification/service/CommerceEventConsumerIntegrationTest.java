
package com.commercescale.notification.service;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "app.outbox.publisher.enabled=false",
        "app.notification.processor.enabled=false",
        "spring.kafka.consumer.enable-auto-commit=false"
})
@Testcontainers
class CommerceEventConsumerIntegrationTest {

    private static final String SOURCE_TOPIC = "commerce.events";
    private static final String DLT_TOPIC = "commerce.events.dlt";
    private static final String CONSUMER_GROUP =
            "commercescale-notifications";

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:17")
                    .withDatabaseName("commercescale_kafka_test")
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

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanNotificationInbox() {
        jdbcTemplate.update("DELETE FROM notification_inbox");
    }

    @Test
    void shouldConsumeKafkaEventAndPersistItInNotificationInbox()
            throws Exception {

        UUID eventId = UUID.randomUUID();

        String message = """
                {
                    "eventId": "%s",
                    "eventType": "ORDER_CREATED",
                    "aggregateType": "ORDER",
                    "aggregateId": 1001,
                    "payload": {
                        "orderId": "1001",
                        "email": "customer@example.com"
                    }
                }
                """.formatted(eventId);

        kafkaTemplate.send(
                SOURCE_TOPIC,
                "ORDER:1001",
                message
        ).get(10, TimeUnit.SECONDS);

        long deadline = System.nanoTime()
                + Duration.ofSeconds(15).toNanos();

        Integer count = 0;

        while (System.nanoTime() < deadline) {

            count = jdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM notification_inbox
                    WHERE event_id = ?
                    """,
                    Integer.class,
                    eventId
            );

            if (count != null && count == 1) {
                break;
            }

            Thread.sleep(100);
        }

        assertEquals(
                1,
                count,
                "Kafka event should be persisted in notification inbox"
        );

        String eventType = jdbcTemplate.queryForObject(
                """
                SELECT event_type
                FROM notification_inbox
                WHERE event_id = ?
                """,
                String.class,
                eventId
        );

        assertEquals("ORDER_CREATED", eventType);

        String aggregateType = jdbcTemplate.queryForObject(
                """
                SELECT aggregate_type
                FROM notification_inbox
                WHERE event_id = ?
                """,
                String.class,
                eventId
        );

        assertEquals("ORDER", aggregateType);

        String aggregateId = jdbcTemplate.queryForObject(
                """
                SELECT aggregate_id::text
                FROM notification_inbox
                WHERE event_id = ?
                """,
                String.class,
                eventId
        );

        assertEquals("1001", aggregateId);
    }

    @Test
    void shouldNotCreateDuplicateInboxRecordsWhenSameEventIsDeliveredTwice()
            throws Exception {

        UUID eventId = UUID.randomUUID();
        TopicPartition partition = new TopicPartition(SOURCE_TOPIC, 0);

        String message = """
                {
                    "eventId": "%s",
                    "eventType": "ORDER_CREATED",
                    "aggregateType": "ORDER",
                    "aggregateId": 2001,
                    "payload": {
                        "orderId": "2001",
                        "email": "customer@example.com"
                    }
                }
                """.formatted(eventId);

        try (AdminClient adminClient = AdminClient.create(
                Map.of(
                        "bootstrap.servers",
                        KAFKA.getBootstrapServers()
                )
        )) {

            long startingOffset = adminClient.listOffsets(
                            Map.of(partition, OffsetSpec.latest())
                    ).all().get(10, TimeUnit.SECONDS)
                    .get(partition).offset();

            kafkaTemplate.send(
                    SOURCE_TOPIC,
                    "ORDER:2001",
                    message
            ).get(10, TimeUnit.SECONDS);

            kafkaTemplate.send(
                    SOURCE_TOPIC,
                    "ORDER:2001",
                    message
            ).get(10, TimeUnit.SECONDS);

            long deadline = System.nanoTime()
                    + Duration.ofSeconds(20).toNanos();

            boolean bothMessagesConsumed = false;

            while (System.nanoTime() < deadline) {

                var committedOffsets = adminClient
                        .listConsumerGroupOffsets(CONSUMER_GROUP)
                        .partitionsToOffsetAndMetadata()
                        .get(5, TimeUnit.SECONDS);

                var committed = committedOffsets.get(partition);

                if (committed != null
                        && committed.offset() >= startingOffset + 2) {

                    bothMessagesConsumed = true;
                    break;
                }

                Thread.sleep(200);
            }

            assertTrue(
                    bothMessagesConsumed,
                    "Consumer group should commit offsets past both messages"
            );
        }

        Integer count = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM notification_inbox
                WHERE event_id = ?
                """,
                Integer.class,
                eventId
        );

        assertEquals(
                1,
                count,
                "Two deliveries of the same event must create only one inbox record"
        );
    }

    @Test
    void invalidEventShouldBeRetriedAndPublishedToDeadLetterTopic()
            throws Exception {

        try (AdminClient adminClient = AdminClient.create(
                Map.of(
                        "bootstrap.servers",
                        KAFKA.getBootstrapServers()
                )
        )) {

            adminClient.createTopics(
                    List.of(new NewTopic(DLT_TOPIC, 1, (short) 1))
            ).all().get(10, TimeUnit.SECONDS);
        }

        Properties consumerProperties = new Properties();

        consumerProperties.put(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                KAFKA.getBootstrapServers()
        );

        consumerProperties.put(
                ConsumerConfig.GROUP_ID_CONFIG,
                "dlt-test-" + UUID.randomUUID()
        );

        consumerProperties.put(
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class.getName()
        );

        consumerProperties.put(
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class.getName()
        );

        consumerProperties.put(
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest"
        );

        consumerProperties.put(
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                "false"
        );

        try (KafkaConsumer<String, String> dltConsumer =
                     new KafkaConsumer<>(consumerProperties)) {

            TopicPartition partition =
                    new TopicPartition(DLT_TOPIC, 0);

            dltConsumer.assign(List.of(partition));
            dltConsumer.seekToBeginning(List.of(partition));

            String invalidMessage = """
                    {
                        "eventId": null,
                        "eventType": "",
                        "aggregateType": "ORDER",
                        "aggregateId": 3001,
                        "payload": {}
                    }
                    """;

            kafkaTemplate.send(
                    SOURCE_TOPIC,
                    "ORDER:3001",
                    invalidMessage
            ).get(10, TimeUnit.SECONDS);

            long deadline = System.nanoTime()
                    + Duration.ofSeconds(25).toNanos();

            ConsumerRecord<String, String> deadLetterRecord = null;

            while (System.nanoTime() < deadline) {

                var records = dltConsumer.poll(
                        Duration.ofMillis(500)
                );

                for (ConsumerRecord<String, String> record : records) {

                    if (invalidMessage.equals(record.value())) {
                        deadLetterRecord = record;
                        break;
                    }
                }

                if (deadLetterRecord != null) {
                    break;
                }
            }

            assertNotNull(
                    deadLetterRecord,
                    "Invalid event should eventually reach the DLT"
            );

            assertEquals(
                    invalidMessage,
                    deadLetterRecord.value()
            );

            assertEquals(
                    0,
                    deadLetterRecord.partition()
            );
        }
    }
}
