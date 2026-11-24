
package com.commercescale.inventory.controller;

import com.commercescale.inventory.dto.CreateInventoryRequest;
import com.commercescale.inventory.dto.InventoryResponse;
import com.commercescale.inventory.service.InventoryService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/inventory")
public class InventoryController {

    private final InventoryService inventoryService;

    public InventoryController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    @PostMapping("/products/{productId}")
    public ResponseEntity<InventoryResponse> createInventory(
            @PathVariable Long productId,
            @Valid @RequestBody CreateInventoryRequest request
    ) {
        InventoryResponse response = inventoryService.createInventory(
                productId,
                request
        );

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }

    @GetMapping("/products/{productId}")
    public ResponseEntity<InventoryResponse> getInventory(
            @PathVariable Long productId
    ) {
        InventoryResponse response =
                inventoryService.getInventory(productId);

        return ResponseEntity.ok(response);
    }
}
