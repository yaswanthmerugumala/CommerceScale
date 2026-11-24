
package com.commercescale.inventory.service;

import com.commercescale.catalog.entity.Product;
import com.commercescale.catalog.repository.ProductRepository;
import com.commercescale.inventory.dto.CreateInventoryRequest;
import com.commercescale.inventory.dto.InventoryResponse;
import com.commercescale.inventory.entity.Inventory;
import com.commercescale.inventory.repository.InventoryRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InventoryServiceTest {

    @Mock
    private InventoryRepository inventoryRepository;

    @Mock
    private ProductRepository productRepository;

    @InjectMocks
    private InventoryService inventoryService;

    private Product sampleProduct() {
        return new Product(
                "Mechanical Keyboard",
                "RGB mechanical keyboard",
                "KEYBOARD-001",
                new BigDecimal("2999.00")
        );
    }

    @Test
    void createInventoryShouldCreateInventorySuccessfully() {
        Product product = sampleProduct();

        when(productRepository.findByIdAndActiveTrue(1L))
                .thenReturn(Optional.of(product));

        when(inventoryRepository.existsByProductId(1L))
                .thenReturn(false);

        when(inventoryRepository.save(any(Inventory.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        InventoryResponse response = inventoryService.createInventory(
                1L,
                new CreateInventoryRequest(100)
        );

        assertEquals("Mechanical Keyboard", response.productName());
        assertEquals("KEYBOARD-001", response.sku());
        assertEquals(100, response.availableQuantity());
        assertEquals(0, response.reservedQuantity());

        verify(inventoryRepository).save(any(Inventory.class));
    }

    @Test
    void createInventoryShouldThrowWhenProductDoesNotExist() {
        when(productRepository.findByIdAndActiveTrue(1L))
                .thenReturn(Optional.empty());

        assertThrows(
                InventoryProductNotFoundException.class,
                () -> inventoryService.createInventory(
                        1L,
                        new CreateInventoryRequest(100)
                )
        );

        verify(inventoryRepository, never()).save(any());
    }

    @Test
    void createInventoryShouldThrowWhenInventoryAlreadyExists() {
        Product product = sampleProduct();

        when(productRepository.findByIdAndActiveTrue(1L))
                .thenReturn(Optional.of(product));

        when(inventoryRepository.existsByProductId(1L))
                .thenReturn(true);

        assertThrows(
                InventoryAlreadyExistsException.class,
                () -> inventoryService.createInventory(
                        1L,
                        new CreateInventoryRequest(100)
                )
        );

        verify(inventoryRepository, never()).save(any());
    }

    @Test
    void getInventoryShouldReturnInventorySuccessfully() {
        Product product = sampleProduct();
        Inventory inventory = new Inventory(product, 100);

        when(inventoryRepository.findByProductId(1L))
                .thenReturn(Optional.of(inventory));

        InventoryResponse response = inventoryService.getInventory(1L);

        assertEquals("Mechanical Keyboard", response.productName());
        assertEquals("KEYBOARD-001", response.sku());
        assertEquals(100, response.availableQuantity());
        assertEquals(0, response.reservedQuantity());
    }

    @Test
    void getInventoryShouldThrowWhenInventoryDoesNotExist() {
        when(inventoryRepository.findByProductId(1L))
                .thenReturn(Optional.empty());

        assertThrows(
                InventoryProductNotFoundException.class,
                () -> inventoryService.getInventory(1L)
        );
    }
}
