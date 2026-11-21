
package com.commercescale.catalog.service;

import com.commercescale.catalog.dto.CreateProductRequest;
import com.commercescale.catalog.dto.ProductResponse;
import com.commercescale.catalog.dto.UpdateProductRequest;
import com.commercescale.catalog.entity.Product;
import com.commercescale.catalog.repository.ProductRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProductServiceTest {

    @Mock
    private ProductRepository productRepository;

    @InjectMocks
    private ProductService productService;

    private Product product;

    @BeforeEach
    void setUp() {
        product = new Product(
                "Mechanical Keyboard",
                "Mechanical keyboard with RGB lighting",
                "KEYBOARD-001",
                new BigDecimal("2999.00")
        );
    }

    @Test
    void createProductShouldNormalizeNameAndSku() {
        CreateProductRequest request = new CreateProductRequest(
                "  Mechanical Keyboard  ",
                "  RGB keyboard  ",
                " keyboard-001 ",
                new BigDecimal("2999.00")
        );

        when(productRepository.existsBySku("KEYBOARD-001"))
                .thenReturn(false);

        when(productRepository.save(any(Product.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ProductResponse response = productService.createProduct(request);

        assertEquals("Mechanical Keyboard", response.name());
        assertEquals("KEYBOARD-001", response.sku());
        assertEquals("RGB keyboard", response.description());

        verify(productRepository).save(any(Product.class));
    }

    @Test
    void createProductShouldRejectDuplicateSku() {
        CreateProductRequest request = new CreateProductRequest(
                "Mechanical Keyboard",
                "RGB keyboard",
                "keyboard-001",
                new BigDecimal("2999.00")
        );

        when(productRepository.existsBySku("KEYBOARD-001"))
                .thenReturn(true);

        assertThrows(
                DuplicateProductSkuException.class,
                () -> productService.createProduct(request)
        );

        verify(productRepository, never()).save(any(Product.class));
    }

    @Test
    void updateProductShouldUpdateProductDetails() {
        UpdateProductRequest request = new UpdateProductRequest(
                "Updated Keyboard",
                "Updated description",
                new BigDecimal("3499.00")
        );

        when(productRepository.findByIdAndActiveTrue(1L))
                .thenReturn(Optional.of(product));

        ProductResponse response =
                productService.updateProduct(1L, request);

        assertEquals("Updated Keyboard", response.name());
        assertEquals("Updated description", response.description());
        assertEquals(new BigDecimal("3499.00"), response.price());
    }

    @Test
    void deactivateProductShouldMarkProductInactive() {
        when(productRepository.findByIdAndActiveTrue(1L))
                .thenReturn(Optional.of(product));

        productService.deactivateProduct(1L);

        assertFalse(product.isActive());
    }

    @Test
    void getProductByIdShouldReturnProduct() {
        when(productRepository.findByIdAndActiveTrue(1L))
                .thenReturn(Optional.of(product));

        ProductResponse response = productService.getProductById(1L);

        assertEquals("Mechanical Keyboard", response.name());
        assertEquals("KEYBOARD-001", response.sku());
    }

    @Test
    void getProductByIdShouldThrowWhenProductDoesNotExist() {
        when(productRepository.findByIdAndActiveTrue(99L))
                .thenReturn(Optional.empty());

        assertThrows(
                ProductNotFoundException.class,
                () -> productService.getProductById(99L)
        );
    }

    @Test
    void getAllProductsShouldReturnMappedPage() {
        Page<Product> productPage = new PageImpl<>(
                List.of(product),
                PageRequest.of(0, 20),
                1
        );

        when(productRepository.findAllByActiveTrue(any()))
                .thenReturn(productPage);

        Page<ProductResponse> response =
                productService.getAllProducts(PageRequest.of(0, 20));

        assertEquals(1, response.getTotalElements());
        assertEquals("KEYBOARD-001", response.getContent().get(0).sku());
    }
}
