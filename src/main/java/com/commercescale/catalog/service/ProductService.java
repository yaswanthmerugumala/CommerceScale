
package com.commercescale.catalog.service;

import com.commercescale.catalog.dto.CreateProductRequest;
import com.commercescale.catalog.dto.ProductResponse;
import com.commercescale.catalog.dto.UpdateProductRequest;
import com.commercescale.catalog.entity.Product;
import com.commercescale.catalog.repository.ProductRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

@Service
public class ProductService {

    private final ProductRepository productRepository;

    public ProductService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    @Transactional
    public ProductResponse createProduct(CreateProductRequest request) {

        String normalizedName = request.name().trim();
        String normalizedSku = request.sku()
                .trim()
                .toUpperCase(Locale.ROOT);

        if (productRepository.existsBySku(normalizedSku)) {
            throw new DuplicateProductSkuException();
        }

        Product product = new Product(
                normalizedName,
                request.description() == null
                        ? null
                        : request.description().trim(),
                normalizedSku,
                request.price()
        );

        Product savedProduct = productRepository.save(product);

        return toResponse(savedProduct);
    }

    @Transactional
    public ProductResponse updateProduct(
            Long id,
            UpdateProductRequest request
    ) {
        Product product = productRepository.findByIdAndActiveTrue(id)
                .orElseThrow(() -> new ProductNotFoundException(id));

        product.updateDetails(
                request.name().trim(),
                request.description() == null
                        ? null
                        : request.description().trim(),
                request.price()
        );

        return toResponse(product);
    }

    @Transactional
    public void deactivateProduct(Long id) {

        Product product = productRepository.findByIdAndActiveTrue(id)
                .orElseThrow(() -> new ProductNotFoundException(id));

        product.deactivate();
    }

    @Transactional(readOnly = true)
    public ProductResponse getProductById(Long id) {

        Product product = productRepository.findByIdAndActiveTrue(id)
                .orElseThrow(() -> new ProductNotFoundException(id));

        return toResponse(product);
    }

    @Transactional(readOnly = true)
    public Page<ProductResponse> getAllProducts(Pageable pageable) {

        return productRepository.findAllByActiveTrue(pageable)
                .map(this::toResponse);
    }

    private ProductResponse toResponse(Product product) {
        return new ProductResponse(
                product.getId(),
                product.getName(),
                product.getDescription(),
                product.getSku(),
                product.getPrice(),
                product.isActive(),
                product.getCreatedAt(),
                product.getUpdatedAt()
        );
    }
}
