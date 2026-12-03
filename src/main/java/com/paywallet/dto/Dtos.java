package com.paywallet.dto;

import com.paywallet.model.TransactionType;
import com.paywallet.model.WalletTransaction;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Request / response payloads, grouped in one file for readability. */
public final class Dtos {

    private Dtos() {
    }

    public record RegisterRequest(
            @NotBlank @Size(max = 100) String name,
            @NotBlank @Email @Size(max = 150) String email,
            @NotBlank @Size(min = 8, max = 72, message = "must be between 8 and 72 characters") String password) {
    }

    public record LoginRequest(
            @NotBlank @Email String email,
            @NotBlank String password) {
    }

    public record TopUpRequest(
            @NotNull @DecimalMin(value = "0.01", message = "must be at least 0.01")
            @Digits(integer = 12, fraction = 2) BigDecimal amount) {
    }

    public record TransferRequest(
            @NotBlank @Email String toEmail,
            @NotNull @DecimalMin(value = "0.01", message = "must be at least 0.01")
            @Digits(integer = 12, fraction = 2) BigDecimal amount) {
    }

    public record UserResponse(Long id, String name, String email) {
    }

    public record AuthResponse(String token, String tokenType, long expiresInSeconds) {
    }

    public record WalletResponse(Long walletId, String ownerEmail, BigDecimal balance) {
    }

    public record TransactionResponse(
            Long id,
            TransactionType type,
            String fromEmail,
            String toEmail,
            BigDecimal amount,
            String idempotencyKey,
            Instant createdAt) {

        public static TransactionResponse from(WalletTransaction t) {
            return new TransactionResponse(
                    t.getId(),
                    t.getType(),
                    t.getFromWallet() == null ? null : t.getFromWallet().getUser().getEmail(),
                    t.getToWallet().getUser().getEmail(),
                    t.getAmount(),
                    t.getIdempotencyKey(),
                    t.getCreatedAt());
        }
    }

    public record PageResponse<T>(List<T> content, int page, int size, long totalElements, int totalPages) {
    }

    public record ErrorResponse(Instant timestamp, int status, String error, String message) {
    }
}
