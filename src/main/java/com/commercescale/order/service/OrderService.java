
package com.commercescale.order.service;

import com.commercescale.cart.dto.CartItemResponse;
import com.commercescale.cart.service.CartService;
import com.commercescale.catalog.entity.Product;
import com.commercescale.catalog.repository.ProductRepository;
import com.commercescale.identity.entity.User;
import com.commercescale.identity.repository.UserRepository;
import com.commercescale.inventory.dto.ReservationResponse;
import com.commercescale.inventory.entity.Reservation;
import com.commercescale.inventory.repository.ReservationRepository;
import com.commercescale.inventory.service.ReservationService;
import com.commercescale.order.dto.OrderItemResponse;
import com.commercescale.order.dto.OrderResponse;
import com.commercescale.order.entity.Order;
import com.commercescale.order.entity.OrderItem;
import com.commercescale.order.repository.OrderRepository;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class OrderService {

    private final CartService cartService;
    private final UserRepository userRepository;
    private final ReservationService reservationService;
    private final OrderRepository orderRepository;
    private final ProductRepository productRepository;
    private final ReservationRepository reservationRepository;

    public OrderService(
            CartService cartService,
            UserRepository userRepository,
            ReservationService reservationService,
            OrderRepository orderRepository,
            ProductRepository productRepository,
            ReservationRepository reservationRepository
    ) {
        this.cartService = cartService;
        this.userRepository = userRepository;
        this.reservationService = reservationService;
        this.orderRepository = orderRepository;
        this.productRepository = productRepository;
        this.reservationRepository = reservationRepository;
    }

    @Transactional
    public OrderResponse checkout(Long userId) {

        // Step 1: Lock and retrieve the user's cart.
        List<CartItemResponse> cartItems =
                cartService.getCartForCheckout(userId);

        // Step 2: Retrieve the user.
        User user = userRepository.findById(userId)
                .orElseThrow(() ->
                        new EntityNotFoundException(
                                "User not found: " + userId
                        )
                );

        // Step 3: Create a new pending-payment order.
        Order order = new Order(user);

        // Step 4: Process cart items in product ID order.
        List<CartItemResponse> sortedItems = cartItems.stream()
                .sorted((first, second) ->
                        first.productId().compareTo(second.productId()))
                .toList();

        for (CartItemResponse cartItem : sortedItems) {

            // Retrieve and lock the current active product.
            Product product = productRepository
                    .findByIdAndActiveTrueForUpdate(cartItem.productId())
                    .orElseThrow(() ->
                            new EntityNotFoundException(
                                    "Active product not found: "
                                            + cartItem.productId()
                            )
                    );

            // Reserve inventory.
            ReservationResponse reservationResponse =
                    reservationService.reserve(
                            product.getId(),
                            cartItem.quantity()
                    );

            // Retrieve the actual reservation entity.
            Reservation reservation = reservationRepository
                    .findById(reservationResponse.id())
                    .orElseThrow(() ->
                            new EntityNotFoundException(
                                    "Reservation not found: "
                                            + reservationResponse.id()
                            )
                    );

            // Create an order item using the current product price.
            OrderItem orderItem = new OrderItem(
                    order,
                    product,
                    reservation,
                    product.getName(),
                    product.getSku(),
                    product.getPrice(),
                    cartItem.quantity()
            );

            order.addItem(orderItem);
        }

        // Step 5: Save the order and its items.
        Order savedOrder = orderRepository.save(order);

        // Step 6: Clear the cart after successful order creation.
        cartService.clearCart(userId);

        // Step 7: Return the order response.
        return mapToOrderResponse(savedOrder);
    }

    // Retrieve all orders belonging to a customer.
    @Transactional(readOnly = true)
    public List<OrderResponse> getOrders(Long userId) {

        return orderRepository
                .findAllByUserIdOrderByCreatedAtDesc(userId)
                .stream()
                .map(this::mapToOrderResponse)
                .toList();
    }

    // Retrieve one order only if it belongs to the customer.
    @Transactional(readOnly = true)
    public OrderResponse getOrder(Long orderId, Long userId) {

        Order order = orderRepository
                .findByIdAndUserId(orderId, userId)
                .orElseThrow(() ->
                        new EntityNotFoundException(
                                "Order not found: " + orderId
                        )
                );

        return mapToOrderResponse(order);
    }

    // Convert an Order entity into its API response.
    private OrderResponse mapToOrderResponse(Order order) {

        List<OrderItemResponse> itemResponses =
                order.getItems().stream()
                        .map(item -> new OrderItemResponse(
                                item.getProduct().getId(),
                                item.getProductName(),
                                item.getSku(),
                                item.getUnitPrice(),
                                item.getQuantity(),
                                item.getLineTotal()
                        ))
                        .toList();

        return new OrderResponse(
                order.getId(),
                order.getStatus(),
                order.getTotalAmount(),
                order.getCreatedAt(),
                itemResponses
        );
    }
}
