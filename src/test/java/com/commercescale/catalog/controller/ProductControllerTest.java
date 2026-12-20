
package com.commercescale.catalog.controller;

import com.commercescale.catalog.dto.CreateProductRequest;
import com.commercescale.catalog.dto.ProductResponse;
import com.commercescale.catalog.dto.UpdateProductRequest;
import com.commercescale.catalog.service.ProductService;
import com.commercescale.common.exception.GlobalExceptionHandler;
import com.commercescale.identity.repository.UserRepository;
import com.commercescale.identity.security.LoginRateLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ProductController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler.class)
class ProductControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ProductService productService;

    @MockitoBean
    private LoginRateLimiter loginRateLimiter;

    @MockitoBean
    private UserRepository userRepository;

    private ProductResponse sampleProduct() {
        Instant now = Instant.now();

        return new ProductResponse(
                1L,
                "Mechanical Keyboard",
                "RGB mechanical keyboard",
                "KEYBOARD-001",
                new BigDecimal("2999.00"),
                true,
                now,
                now
        );
    }

    @Test
    void createProductShouldReturn201() throws Exception {

        when(productService.createProduct(any(CreateProductRequest.class)))
                .thenReturn(sampleProduct());

        String request = """
                {
                    "name": "Mechanical Keyboard",
                    "description": "RGB mechanical keyboard",
                    "sku": "KEYBOARD-001",
                    "price": 2999.00
                }
                """;

        mockMvc.perform(post("/api/v1/products")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.sku").value("KEYBOARD-001"));
    }

    @Test
    void createProductShouldReturn400ForInvalidRequest() throws Exception {

        String request = """
                {
                    "name": "",
                    "description": "Test product",
                    "sku": "",
                    "price": 0
                }
                """;

        mockMvc.perform(post("/api/v1/products")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isBadRequest());

        verify(productService, never())
                .createProduct(any(CreateProductRequest.class));
    }

    @Test
    void getProductByIdShouldReturn200() throws Exception {

        when(productService.getProductById(1L))
                .thenReturn(sampleProduct());

        mockMvc.perform(get("/api/v1/products/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Mechanical Keyboard"));
    }

    @Test
    void updateProductShouldReturn200() throws Exception {

        when(productService.updateProduct(
                eq(1L),
                any(UpdateProductRequest.class)
        )).thenReturn(sampleProduct());

        String request = """
                {
                    "name": "Updated Keyboard",
                    "description": "Updated description",
                    "price": 3499.00
                }
                """;

        mockMvc.perform(put("/api/v1/products/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isOk());
    }

    @Test
    void deactivateProductShouldReturn204() throws Exception {

        doNothing().when(productService).deactivateProduct(1L);

        mockMvc.perform(delete("/api/v1/products/1"))
                .andExpect(status().isNoContent());

        verify(productService).deactivateProduct(1L);
    }

    @Test
    void getAllProductsShouldReturn400ForInvalidPageSize() throws Exception {

        mockMvc.perform(get("/api/v1/products")
                        .param("page", "0")
                        .param("size", "101"))
                .andExpect(status().isBadRequest());

        verify(productService, never()).getAllProducts(any());
    }
}
