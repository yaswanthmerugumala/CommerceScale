
package com.commercescale.inventory.controller;

import com.commercescale.common.exception.GlobalExceptionHandler;
import com.commercescale.identity.repository.UserRepository;
import com.commercescale.identity.security.LoginRateLimiter;
import com.commercescale.inventory.dto.CreateInventoryRequest;
import com.commercescale.inventory.dto.InventoryResponse;
import com.commercescale.inventory.service.InventoryService;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.SQLException;
import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(InventoryController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler.class)
class InventoryControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private InventoryService inventoryService;

    @MockitoBean
    private LoginRateLimiter loginRateLimiter;

    @MockitoBean
    private UserRepository userRepository;

    private InventoryResponse sampleInventory() {
        Instant now = Instant.now();

        return new InventoryResponse(
                1L,
                10L,
                "Mechanical Keyboard",
                "KEYBOARD-001",
                100,
                0,
                0L,
                now,
                now
        );
    }

    @Test
    void createInventoryShouldReturn201() throws Exception {
        when(inventoryService.createInventory(
                eq(10L),
                any(CreateInventoryRequest.class)
        )).thenReturn(sampleInventory());

        String request = """
                {
                    "initialQuantity": 100
                }
                """;

        mockMvc.perform(post("/api/v1/inventory/products/10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.productId").value(10))
                .andExpect(jsonPath("$.availableQuantity").value(100))
                .andExpect(jsonPath("$.reservedQuantity").value(0));
    }

    @Test
    void createInventoryShouldReturn409ForConcurrentDuplicate()
            throws Exception {

        ConstraintViolationException constraintException =
                new ConstraintViolationException(
                        "Duplicate inventory",
                        new SQLException("Duplicate key"),
                        "inventory_product_id_key"
                );

        when(inventoryService.createInventory(
                eq(10L),
                any(CreateInventoryRequest.class)
        )).thenThrow(
                new DataIntegrityViolationException(
                        "Inventory already exists",
                        constraintException
                )
        );

        String request = """
                {
                    "initialQuantity": 100
                }
                """;

        mockMvc.perform(post("/api/v1/inventory/products/10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.message")
                        .value("Inventory already exists for this product"));
    }

    @Test
    void createInventoryShouldReturn500ForUnrelatedConstraintViolation()
            throws Exception {

        ConstraintViolationException constraintException =
                new ConstraintViolationException(
                        "Foreign key violation",
                        new SQLException("Foreign key violation"),
                        "fk_inventory_product"
                );

        when(inventoryService.createInventory(
                eq(10L),
                any(CreateInventoryRequest.class)
        )).thenThrow(
                new DataIntegrityViolationException(
                        "Database integrity violation",
                        constraintException
                )
        );

        String request = """
                {
                    "initialQuantity": 100
                }
                """;

        mockMvc.perform(post("/api/v1/inventory/products/10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.error")
                        .value("Internal Server Error"));
    }

    @Test
    void createInventoryShouldReturn400ForNegativeQuantity()
            throws Exception {

        String request = """
                {
                    "initialQuantity": -10
                }
                """;

        mockMvc.perform(post("/api/v1/inventory/products/10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isBadRequest());

        verify(inventoryService, never())
                .createInventory(anyLong(), any(CreateInventoryRequest.class));
    }

    @Test
    void createInventoryShouldReturn400WhenQuantityIsMissing()
            throws Exception {

        String request = "{}";

        mockMvc.perform(post("/api/v1/inventory/products/10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isBadRequest());

        verify(inventoryService, never())
                .createInventory(anyLong(), any(CreateInventoryRequest.class));
    }

    @Test
    void getInventoryShouldReturn200() throws Exception {
        when(inventoryService.getInventory(10L))
                .thenReturn(sampleInventory());

        mockMvc.perform(get("/api/v1/inventory/products/10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productId").value(10))
                .andExpect(jsonPath("$.productName")
                        .value("Mechanical Keyboard"))
                .andExpect(jsonPath("$.availableQuantity").value(100));
    }
}
