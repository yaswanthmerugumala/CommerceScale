package com.commercescale.payment.provider;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "app.payment.reconciliation.enabled=false",
        "app.outbox.publisher.enabled=false",
        "app.notification.processor.enabled=false",
        "spring.kafka.listener.auto-startup=false"
})
@Testcontainers
class SimulatedPaymentProviderTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:17");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add(
                "app.jwt.secret",
                () -> "dGVzdC1qd3Qtc2VjcmV0LWtleS1mb3ItY29tbWVyY2VzY2FsZS0yMDI2"
        );
    }

    @Autowired
    private SimulatedPaymentProvider provider;

    @Autowired
    private SimulatedProviderTransactionRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void lookupBeforePaymentShouldReturnUnknownWithoutCreatingRecord() {

        String key = uniqueKey();

        PaymentProvider.PaymentResult result =
                provider.lookupPayment(key);

        assertEquals(
                PaymentProvider.PaymentResult.Outcome.UNKNOWN,
                result.outcome()
        );

        assertNull(result.providerReference());

        assertTrue(repository.findByIdempotencyKey(key).isEmpty());
    }

    @Test
    void lookupAfterApprovedPaymentShouldReturnSameResult() {

        String key = uniqueKey();

        PaymentProvider.PaymentResult processed =
                provider.processPayment(key);

        PaymentProvider.PaymentResult lookedUp =
                provider.lookupPayment(key);

        assertEquals(
                PaymentProvider.PaymentResult.Outcome.APPROVED,
                processed.outcome()
        );

        assertEquals(processed, lookedUp);
    }

    @Test
    void paymentShouldSurviveProviderRecreation() {

        String key = uniqueKey();

        PaymentProvider.PaymentResult original =
                provider.processPayment(key);

        SimulatedPaymentProvider recreatedProvider =
                new SimulatedPaymentProvider(false, repository);

        PaymentProvider.PaymentResult recovered =
                recreatedProvider.lookupPayment(key);

        assertEquals(original, recovered);
    }

    @Test
    void repeatedPaymentProcessingShouldReturnSameResult() {

        String key = uniqueKey();

        PaymentProvider.PaymentResult first =
                provider.processPayment(key);

        PaymentProvider.PaymentResult second =
                provider.processPayment(key);

        assertEquals(first, second);

        Integer count = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM simulated_provider_transactions
                WHERE idempotency_key = ?
                """,
                Integer.class,
                key
        );

        assertEquals(1, count);
    }

    @Test
    void concurrentRequestsShouldCreateOnlyOneProviderTransaction()
            throws Exception {

        String key = uniqueKey();
        int requestCount = 8;

        ExecutorService executor =
                Executors.newFixedThreadPool(requestCount);

        CountDownLatch ready = new CountDownLatch(requestCount);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<Future<PaymentProvider.PaymentResult>> futures =
                    new ArrayList<>();

            for (int i = 0; i < requestCount; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return provider.processPayment(key);
                }));
            }

            ready.await();
            start.countDown();

            PaymentProvider.PaymentResult expected =
                    futures.get(0).get();

            for (Future<PaymentProvider.PaymentResult> future : futures) {
                assertEquals(expected, future.get());
            }

            Integer count = jdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM simulated_provider_transactions
                    WHERE idempotency_key = ?
                    """,
                    Integer.class,
                    key
            );

            assertEquals(1, count);

        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentRequestsWithDifferentProposedOutcomesShouldReturnPersistedWinner()
            throws Exception {

        String key = uniqueKey();

        SimulatedPaymentProvider decliningProvider =
                new SimulatedPaymentProvider(true, repository);

        TransactionTemplate transactionTemplate =
                new TransactionTemplate(transactionManager);

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {
            Future<PaymentProvider.PaymentResult> approvedFuture =
                    executor.submit(() -> {
                        ready.countDown();
                        start.await();

                        return provider.processPayment(key);
                    });

            Future<PaymentProvider.PaymentResult> declinedFuture =
                    executor.submit(() -> {
                        ready.countDown();
                        start.await();

                        return transactionTemplate.execute(status ->
                                decliningProvider.processPayment(key)
                        );
                    });

            ready.await();
            start.countDown();

            PaymentProvider.PaymentResult approvedCallerResult =
                    approvedFuture.get();

            PaymentProvider.PaymentResult declinedCallerResult =
                    declinedFuture.get();

            // Both callers must receive the same persisted result.
            assertEquals(
                    approvedCallerResult,
                    declinedCallerResult
            );

            // The persisted result must be one of the two proposed outcomes.
            assertTrue(
                    approvedCallerResult.outcome()
                            == PaymentProvider.PaymentResult.Outcome.APPROVED
                            || approvedCallerResult.outcome()
                            == PaymentProvider.PaymentResult.Outcome.DECLINED
            );

            // A subsequent lookup must return the same winning result.
            PaymentProvider.PaymentResult persistedResult =
                    provider.lookupPayment(key);

            assertEquals(
                    approvedCallerResult,
                    persistedResult
            );

            // Exactly one provider transaction must exist.
            Integer count = jdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM simulated_provider_transactions
                    WHERE idempotency_key = ?
                    """,
                    Integer.class,
                    key
            );

            assertEquals(1, count);

        } finally {
            executor.shutdownNow();
        }
    }

    private String uniqueKey() {
        return "test-" + UUID.randomUUID();
    }
}