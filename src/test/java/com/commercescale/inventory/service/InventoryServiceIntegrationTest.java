package com.commercescale.inventory.service;

import com.commercescale.AbstractPostgresIntegrationTest;
import com.commercescale.catalog.entity.Product;
import com.commercescale.catalog.repository.ProductRepository;
import com.commercescale.inventory.dto.CreateInventoryRequest;
import com.commercescale.inventory.repository.InventoryRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class InventoryServiceIntegrationTest
        extends AbstractPostgresIntegrationTest {

    private static final String INVENTORY_UNIQUE_CONSTRAINT =
            "inventory_product_id_key";

    @Autowired
    private InventoryService inventoryService;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private InventoryRepository inventoryRepository;

    @Test
    void concurrentInventoryCreationShouldPersistOnlyOneInventory()
            throws Exception {

        Product product = productRepository.saveAndFlush(
                new Product(
                        "Concurrent Keyboard",
                        "Integration test product",
                        "CONCURRENT-KEYBOARD-001",
                        new BigDecimal("2999.00")
                )
        );

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Callable<String> createInventory = () -> {
                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Timed out waiting to start"
                    );
                }

                try {
                    inventoryService.createInventory(
                            product.getId(),
                            new CreateInventoryRequest(100)
                    );
                    return "CREATED";

                } catch (InventoryAlreadyExistsException exception) {
                    return "ALREADY_EXISTS";

                } catch (DataIntegrityViolationException exception) {
                    if (hasExpectedUniqueConstraint(exception)) {
                        return "DUPLICATE_KEY";
                    }

                    throw exception;
                }
            };

            Future<String> first = executor.submit(createInventory);
            Future<String> second = executor.submit(createInventory);

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();

            List<String> results = List.of(
                    first.get(30, TimeUnit.SECONDS),
                    second.get(30, TimeUnit.SECONDS)
            );

            assertEquals(
                    1,
                    results.stream()
                            .filter("CREATED"::equals)
                            .count(),
                    results.toString()
            );

            assertEquals(
                    1,
                    results.stream()
                            .filter(result ->
                                    result.equals("ALREADY_EXISTS")
                                            || result.equals("DUPLICATE_KEY"))
                            .count(),
                    results.toString()
            );

            assertEquals(
                    1,
                    inventoryRepository.findAll().stream()
                            .filter(inventory ->
                                    inventory.getProduct().getId()
                                            .equals(product.getId()))
                            .count()
            );

        } finally {
            executor.shutdownNow();
        }
    }

    private boolean hasExpectedUniqueConstraint(Throwable exception) {
        Throwable current = exception;

        while (current != null) {
            if (current instanceof ConstraintViolationException violation
                    && INVENTORY_UNIQUE_CONSTRAINT.equals(
                    violation.getConstraintName())) {
                return true;
            }

            current = current.getCause();
        }

        return false;
    }
}
