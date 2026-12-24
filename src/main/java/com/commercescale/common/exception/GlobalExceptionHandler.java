
package com.commercescale.common.exception;

import com.commercescale.catalog.service.DuplicateProductSkuException;
import com.commercescale.catalog.service.ProductNotFoundException;
import com.commercescale.identity.service.EmailAlreadyExistsException;
import com.commercescale.identity.service.InvalidCredentialsException;
import com.commercescale.identity.service.InvalidRefreshTokenException;
import com.commercescale.identity.service.RefreshTokenReuseException;
import com.commercescale.inventory.service.InventoryAlreadyExistsException;
import com.commercescale.inventory.service.InventoryProductNotFoundException;
import com.commercescale.inventory.service.InvalidReservationStateException;
import jakarta.persistence.EntityNotFoundException;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private static final String INVENTORY_PRODUCT_UNIQUE_CONSTRAINT =
            "inventory_product_id_key";

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> handleIllegalArgument(
            IllegalArgumentException exception
    ) {
        return buildResponse(
                HttpStatus.BAD_REQUEST,
                "Bad Request",
                exception.getMessage(),
                null
        );
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ApiError> handleIllegalState(
            IllegalStateException exception
    ) {
        return buildResponse(
                HttpStatus.CONFLICT,
                "Conflict",
                exception.getMessage(),
                null
        );
    }

    @ExceptionHandler(EmailAlreadyExistsException.class)
    public ResponseEntity<ApiError> handleEmailAlreadyExists(
            EmailAlreadyExistsException exception
    ) {
        return buildResponse(
                HttpStatus.CONFLICT,
                "Conflict",
                exception.getMessage(),
                null
        );
    }

    @ExceptionHandler(DuplicateProductSkuException.class)
    public ResponseEntity<ApiError> handleDuplicateProductSku(
            DuplicateProductSkuException exception
    ) {
        return buildResponse(
                HttpStatus.CONFLICT,
                "Conflict",
                exception.getMessage(),
                null
        );
    }

    @ExceptionHandler(InventoryAlreadyExistsException.class)
    public ResponseEntity<ApiError> handleInventoryAlreadyExists(
            InventoryAlreadyExistsException exception
    ) {
        return buildResponse(
                HttpStatus.CONFLICT,
                "Conflict",
                exception.getMessage(),
                null
        );
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleDataIntegrityViolation(
            DataIntegrityViolationException exception
    ) {
        if (hasConstraintViolation(
                exception,
                INVENTORY_PRODUCT_UNIQUE_CONSTRAINT
        )) {
            return buildResponse(
                    HttpStatus.CONFLICT,
                    "Conflict",
                    "Inventory already exists for this product",
                    null
            );
        }

        LOGGER.error(
                "Unexpected database integrity violation",
                exception
        );

        return buildResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Internal Server Error",
                "An unexpected error occurred",
                null
        );
    }

    private boolean hasConstraintViolation(
            Throwable exception,
            String expectedConstraint
    ) {
        Throwable current = exception;

        while (current != null) {
            if (current instanceof ConstraintViolationException violation
                    && expectedConstraint.equals(
                    violation.getConstraintName()
            )) {
                return true;
            }

            current = current.getCause();
        }

        return false;
    }

    @ExceptionHandler(InvalidReservationStateException.class)
    public ResponseEntity<ApiError> handleInvalidReservationState(
            InvalidReservationStateException exception
    ) {
        return buildResponse(
                HttpStatus.CONFLICT,
                "Conflict",
                exception.getMessage(),
                null
        );
    }

    @ExceptionHandler(ProductNotFoundException.class)
    public ResponseEntity<ApiError> handleProductNotFound(
            ProductNotFoundException exception
    ) {
        return buildResponse(
                HttpStatus.NOT_FOUND,
                "Not Found",
                exception.getMessage(),
                null
        );
    }

    @ExceptionHandler(InventoryProductNotFoundException.class)
    public ResponseEntity<ApiError> handleInventoryProductNotFound(
            InventoryProductNotFoundException exception
    ) {
        return buildResponse(
                HttpStatus.NOT_FOUND,
                "Not Found",
                exception.getMessage(),
                null
        );
    }

    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<ApiError> handleEntityNotFound(
            EntityNotFoundException exception
    ) {
        return buildResponse(
                HttpStatus.NOT_FOUND,
                "Not Found",
                exception.getMessage(),
                null
        );
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidationErrors(
            MethodArgumentNotValidException exception
    ) {
        Map<String, String> validationErrors = new LinkedHashMap<>();

        exception.getBindingResult().getFieldErrors().forEach(fieldError ->
                validationErrors.put(
                        fieldError.getField(),
                        fieldError.getDefaultMessage()
                )
        );

        return buildResponse(
                HttpStatus.BAD_REQUEST,
                "Validation Failed",
                "Please check the submitted fields",
                validationErrors
        );
    }

    @ExceptionHandler(InvalidCredentialsException.class)
    public ResponseEntity<ApiError> handleInvalidCredentials(
            InvalidCredentialsException exception
    ) {
        return buildResponse(
                HttpStatus.UNAUTHORIZED,
                "Unauthorized",
                exception.getMessage(),
                null
        );
    }

    @ExceptionHandler({
            InvalidRefreshTokenException.class,
            RefreshTokenReuseException.class
    })
    public ResponseEntity<ApiError> handleInvalidRefreshToken(
            RuntimeException exception
    ) {
        return buildResponse(
                HttpStatus.UNAUTHORIZED,
                "Unauthorized",
                "Invalid or expired refresh token",
                null
        );
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpectedException(
            Exception exception
    ) {
        LOGGER.error("Unexpected error while processing request", exception);

        return buildResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Internal Server Error",
                "An unexpected error occurred",
                null
        );
    }

    private ResponseEntity<ApiError> buildResponse(
            HttpStatus status,
            String error,
            String message,
            Map<String, String> fieldErrors
    ) {
        ApiError apiError = new ApiError(
                Instant.now(),
                status.value(),
                error,
                message,
                fieldErrors
        );

        return ResponseEntity.status(status).body(apiError);
    }

    public record ApiError(
            Instant timestamp,
            int status,
            String error,
            String message,
            Map<String, String> fieldErrors
    ) {
    }
}
