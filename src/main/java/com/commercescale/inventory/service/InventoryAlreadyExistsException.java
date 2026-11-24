package com.commercescale.inventory.service;

public class InventoryAlreadyExistsException extends RuntimeException {

    public InventoryAlreadyExistsException(Long productId) {
        super("Inventory already exists for product ID: " + productId);
    }
}