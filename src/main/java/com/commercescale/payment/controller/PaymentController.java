
package com.commercescale.payment.controller;

import com.commercescale.identity.dto.CurrentUserResponse;
import com.commercescale.identity.service.CurrentUserService;
import com.commercescale.payment.dto.PaymentRequest;
import com.commercescale.payment.dto.PaymentResponse;
import com.commercescale.payment.service.PaymentService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private final PaymentService paymentService;
    private final CurrentUserService currentUserService;

    public PaymentController(
            PaymentService paymentService,
            CurrentUserService currentUserService
    ) {
        this.paymentService = paymentService;
        this.currentUserService = currentUserService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentResponse processPayment(
            @Valid @RequestBody PaymentRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            Authentication authentication
    ) {
        CurrentUserResponse currentUser =
                currentUserService.getCurrentUser(authentication);

        return paymentService.processPayment(
                request.orderId(),
                currentUser.id(),
                idempotencyKey
        );
    }
}
