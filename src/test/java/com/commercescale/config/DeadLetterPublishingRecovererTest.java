
package com.commercescale.config;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.support.SendResult;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DeadLetterPublishingRecovererTest {

    @Test
    void shouldThrowWhenDeadLetterPublishingFails() {

        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafkaTemplate =
                mock(KafkaTemplate.class);

        CompletableFuture<SendResult<String, String>> failedSend =
                new CompletableFuture<>();

        failedSend.completeExceptionally(
                new RuntimeException("Simulated Kafka publishing failure")
        );

        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(failedSend);

        DeadLetterPublishingRecoverer recoverer =
                new DeadLetterPublishingRecoverer(
                        kafkaTemplate,
                        (record, exception) ->
                                new org.apache.kafka.common.TopicPartition(
                                        record.topic() + ".dlt",
                                        record.partition()
                                )
                );

        recoverer.setFailIfSendResultIsError(true);

        ConsumerRecord<String, String> originalRecord =
                new ConsumerRecord<>(
                        "commerce.events",
                        0,
                        10L,
                        "ORDER:4001",
                        "{\"eventId\":null}"
                );

        assertThrows(
                RuntimeException.class,
                () -> recoverer.accept(
                        originalRecord,
                        new RuntimeException("Simulated processing failure")
                ),
                "Failed DLT publishing must propagate an exception"
        );
    }
}
