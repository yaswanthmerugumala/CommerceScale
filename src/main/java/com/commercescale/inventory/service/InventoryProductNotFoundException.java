package com.commercescale.inventory.service;

public class InventoryProductNotFoundException extends RuntimeException {

    public InventoryProductNotFoundException(Long productId) {
        super("Product not found or inactive with ID: " + productId);
    }
}