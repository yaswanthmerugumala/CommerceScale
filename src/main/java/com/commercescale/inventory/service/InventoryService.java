
package com.commercescale.inventory.service;

import com.commercescale.catalog.entity.Product;
import com.commercescale.catalog.repository.ProductRepository;
import com.commercescale.inventory.dto.CreateInventoryRequest;
import com.commercescale.inventory.dto.InventoryResponse;
import com.commercescale.inventory.entity.Inventory;
import com.commercescale.inventory.repository.InventoryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InventoryService {

    private final InventoryRepository inventoryRepository;
    private final ProductRepository productRepository;

    public InventoryService(
            InventoryRepository inventoryRepository,
            ProductRepository productRepository
    ) {
        this.inventoryRepository = inventoryRepository;
        this.productRepository = productRepository;
    }

    @Transactional
    public InventoryResponse createInventory(
            Long productId,
            CreateInventoryRequest request
    ) {
        Product product = productRepository
                .findByIdAndActiveTrue(productId)
                .orElseThrow(() ->
                        new InventoryProductNotFoundException(productId)
                );

        if (inventoryRepository.existsByProductId(productId)) {
            throw new InventoryAlreadyExistsException(productId);
        }

        Inventory inventory = new Inventory(
                product,
                request.initialQuantity()
        );

        Inventory savedInventory = inventoryRepository.save(inventory);

        return toResponse(savedInventory);
    }

    @Transactional(readOnly = true)
    public InventoryResponse getInventory(Long productId) {
        Inventory inventory = inventoryRepository
                .findByProductId(productId)
                .orElseThrow(() ->
                        new InventoryProductNotFoundException(productId)
                );

        return toResponse(inventory);
    }

    private InventoryResponse toResponse(Inventory inventory) {
        Product product = inventory.getProduct();

        return new InventoryResponse(
                inventory.getId(),
                product.getId(),
                product.getName(),
                product.getSku(),
                inventory.getAvailableQuantity(),
                inventory.getReservedQuantity(),
                inventory.getVersion(),
                inventory.getCreatedAt(),
                inventory.getUpdatedAt()
        );
    }
}
