
package com.commercescale.catalog.service;

public class DuplicateProductSkuException extends RuntimeException {

    public DuplicateProductSkuException() {
        super("A product with this SKU already exists");
    }
}
