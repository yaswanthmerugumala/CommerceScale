
package com.commercescale.cart.controller;

import com.commercescale.cart.dto.CartItemResponse;
import com.commercescale.cart.service.CartService;
import com.commercescale.common.exception.GlobalExceptionHandler;
import com.commercescale.identity.dto.CurrentUserResponse;
import com.commercescale.identity.repository.UserRepository;
import com.commercescale.identity.security.LoginRateLimiter;
import com.commercescale.identity.service.CurrentUserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(CartController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler.class)
class CartControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CartService cartService;

    @MockitoBean
    private CurrentUserService currentUserService;

    @MockitoBean
    private LoginRateLimiter loginRateLimiter;

    @MockitoBean
    private UserRepository userRepository;

    private Authentication authentication() {
        return mock(Authentication.class);
    }

    private void mockCurrentUser(Authentication authentication) {
        when(currentUserService.getCurrentUser(authentication))
                .thenReturn(new CurrentUserResponse(1L, "user@example.com"));
    }

    private CartItemResponse sampleItem() {
        return new CartItemResponse(
                10L,
                "Mechanical Keyboard",
                "KEYBOARD-001",
                new BigDecimal("2999.00"),
                2,
                new BigDecimal("5998.00")
        );
    }

    @Test
    void getCartShouldReturn200() throws Exception {
        Authentication authentication = authentication();
        mockCurrentUser(authentication);

        when(cartService.getCart(1L))
                .thenReturn(List.of(sampleItem()));

        mockMvc.perform(get("/api/v1/cart")
                        .principal(authentication))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].productName")
                        .value("Mechanical Keyboard"))
                .andExpect(jsonPath("$[0].quantity").value(2));

        verify(cartService).getCart(1L);
    }

    @Test
    void addItemShouldReturn201() throws Exception {
        Authentication authentication = authentication();
        mockCurrentUser(authentication);

        when(cartService.addItem(1L, 10L, 2))
                .thenReturn(List.of(sampleItem()));

        String request = """
                {
                    "productId": 10,
                    "quantity": 2
                }
                """;

        mockMvc.perform(post("/api/v1/cart/items")
                        .principal(authentication)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$[0].quantity").value(2));

        verify(cartService).addItem(1L, 10L, 2);
    }

    @Test
    void addItemShouldReturn400ForInvalidQuantity() throws Exception {
        Authentication authentication = authentication();
        mockCurrentUser(authentication);

        String request = """
                {
                    "productId": 10,
                    "quantity": 0
                }
                """;

        mockMvc.perform(post("/api/v1/cart/items")
                        .principal(authentication)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isBadRequest());

        verify(cartService, never())
                .addItem(any(), any(), anyInt());
    }

    @Test
    void updateItemShouldReturn200() throws Exception {
        Authentication authentication = authentication();
        mockCurrentUser(authentication);

        when(cartService.updateItem(1L, 10L, 5))
                .thenReturn(List.of(sampleItem()));

        String request = """
                {
                    "quantity": 5
                }
                """;

        mockMvc.perform(put("/api/v1/cart/items/10")
                        .principal(authentication)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isOk());

        verify(cartService).updateItem(1L, 10L, 5);
    }

    @Test
    void removeItemShouldReturn200() throws Exception {
        Authentication authentication = authentication();
        mockCurrentUser(authentication);

        when(cartService.removeItem(1L, 10L))
                .thenReturn(List.of());

        mockMvc.perform(delete("/api/v1/cart/items/10")
                        .principal(authentication))
                .andExpect(status().isOk());

        verify(cartService).removeItem(1L, 10L);
    }

    @Test
    void clearCartShouldReturn204() throws Exception {
        Authentication authentication = authentication();
        mockCurrentUser(authentication);

        doNothing().when(cartService).clearCart(1L);

        mockMvc.perform(delete("/api/v1/cart")
                        .principal(authentication))
                .andExpect(status().isNoContent());

        verify(cartService).clearCart(1L);
    }
}
