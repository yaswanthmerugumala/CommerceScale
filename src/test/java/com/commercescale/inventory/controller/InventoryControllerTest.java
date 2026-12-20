
package com.commercescale.inventory.controller;

import com.commercescale.common.exception.GlobalExceptionHandler;
import com.commercescale.identity.repository.UserRepository;
import com.commercescale.identity.security.LoginRateLimiter;
import com.commercescale.inventory.dto.CreateInventoryRequest;
import com.commercescale.inventory.dto.InventoryResponse;
import com.commercescale.inventory.service.InventoryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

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
