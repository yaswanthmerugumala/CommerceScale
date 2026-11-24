
package com.commercescale.order.controller;

import com.commercescale.identity.dto.CurrentUserResponse;
import com.commercescale.identity.service.CurrentUserService;
import com.commercescale.order.dto.OrderResponse;
import com.commercescale.order.service.OrderService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/orders")
public class OrderController {

    private final OrderService orderService;
    private final CurrentUserService currentUserService;

    public OrderController(
            OrderService orderService,
            CurrentUserService currentUserService
    ) {
        this.orderService = orderService;
        this.currentUserService = currentUserService;
    }

    @PostMapping("/checkout")
    @ResponseStatus(HttpStatus.CREATED)
    public OrderResponse checkout(Authentication authentication) {

        // Extract the authenticated user's identity from the JWT.
        CurrentUserResponse currentUser =
                currentUserService.getCurrentUser(authentication);

        // Create an order for that authenticated user.
        return orderService.checkout(currentUser.id());
    }

    // Retrieve all orders belonging to the authenticated customer.
    @GetMapping
    public List<OrderResponse> getOrders(Authentication authentication) {

        CurrentUserResponse currentUser =
                currentUserService.getCurrentUser(authentication);

        return orderService.getOrders(currentUser.id());
    }

    // Retrieve one order belonging to the authenticated customer.
    @GetMapping("/{orderId}")
    public OrderResponse getOrder(
            @PathVariable Long orderId,
            Authentication authentication
    ) {

        CurrentUserResponse currentUser =
                currentUserService.getCurrentUser(authentication);

        return orderService.getOrder(orderId, currentUser.id());
    }
}
