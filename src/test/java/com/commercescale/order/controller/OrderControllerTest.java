
package com.commercescale.order.controller;

import com.commercescale.identity.dto.CurrentUserResponse;
import com.commercescale.identity.security.LoginRateLimiter;
import com.commercescale.identity.service.CurrentUserService;
import com.commercescale.order.dto.OrderResponse;
import com.commercescale.order.entity.OrderStatus;
import com.commercescale.order.service.OrderService;
import com.commercescale.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest
@AutoConfigureMockMvc
class OrderControllerTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private OrderService orderService;

    @MockitoBean
    private CurrentUserService currentUserService;

    @MockitoBean
    private LoginRateLimiter loginRateLimiter;

    @Test
    void checkoutShouldCreateOrderForAuthenticatedUser() throws Exception {

        // Arrange.
        CurrentUserResponse currentUser =
                new CurrentUserResponse(1L, "customer@example.com");

        OrderResponse orderResponse = new OrderResponse(
                500L,
                OrderStatus.PENDING_PAYMENT,
                new BigDecimal("5998.00"),
                Instant.parse("2026-11-24T10:00:00Z"),
                List.of()
        );

        when(currentUserService.getCurrentUser(any()))
                .thenReturn(currentUser);

        when(orderService.checkout(1L))
                .thenReturn(orderResponse);

        // Act and Assert.
        mockMvc.perform(post("/api/v1/orders/checkout")
                        .with(jwt().jwt(jwt -> jwt.subject("1"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderId").value(500))
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.totalAmount").value(5998.00));

        verify(currentUserService).getCurrentUser(any());
        verify(orderService).checkout(1L);
    }

    @Test
    void checkoutShouldRejectUnauthenticatedRequest() throws Exception {

        mockMvc.perform(post("/api/v1/orders/checkout"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(currentUserService);
        verifyNoInteractions(orderService);
    }

    @Test
    void getOrdersShouldReturnAuthenticatedUsersOrders() throws Exception {

        // Arrange.
        CurrentUserResponse currentUser =
                new CurrentUserResponse(1L, "customer@example.com");

        OrderResponse orderResponse = new OrderResponse(
                500L,
                OrderStatus.PENDING_PAYMENT,
                new BigDecimal("5998.00"),
                Instant.parse("2026-11-24T10:00:00Z"),
                List.of()
        );

        when(currentUserService.getCurrentUser(any()))
                .thenReturn(currentUser);

        when(orderService.getOrders(1L))
                .thenReturn(List.of(orderResponse));

        // Act and Assert.
        mockMvc.perform(get("/api/v1/orders")
                        .with(jwt().jwt(jwt -> jwt.subject("1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].orderId").value(500))
                .andExpect(jsonPath("$[0].status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$[0].totalAmount").value(5998.00));

        verify(currentUserService).getCurrentUser(any());
        verify(orderService).getOrders(1L);
    }

    @Test
    void getOrderShouldReturnOrderForAuthenticatedUser() throws Exception {

        // Arrange.
        CurrentUserResponse currentUser =
                new CurrentUserResponse(1L, "customer@example.com");

        OrderResponse orderResponse = new OrderResponse(
                500L,
                OrderStatus.PENDING_PAYMENT,
                new BigDecimal("5998.00"),
                Instant.parse("2026-11-24T10:00:00Z"),
                List.of()
        );

        when(currentUserService.getCurrentUser(any()))
                .thenReturn(currentUser);

        when(orderService.getOrder(500L, 1L))
                .thenReturn(orderResponse);

        // Act and Assert.
        mockMvc.perform(get("/api/v1/orders/500")
                        .with(jwt().jwt(jwt -> jwt.subject("1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(500))
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.totalAmount").value(5998.00));

        verify(currentUserService).getCurrentUser(any());
        verify(orderService).getOrder(500L, 1L);
    }

    @Test
    void getOrdersShouldRejectUnauthenticatedRequest() throws Exception {

        mockMvc.perform(get("/api/v1/orders"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(currentUserService);
        verifyNoInteractions(orderService);
    }

    @Test
    void getOrderShouldRejectUnauthenticatedRequest() throws Exception {

        mockMvc.perform(get("/api/v1/orders/500"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(currentUserService);
        verifyNoInteractions(orderService);
    }
}
