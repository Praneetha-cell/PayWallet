package com.paywallet.controller;

import com.paywallet.dto.Dtos.*;
import com.paywallet.service.WalletService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
@Tag(name = "Wallet")
@SecurityRequirement(name = "bearerAuth")
public class WalletController {

    private final WalletService walletService;

    public WalletController(WalletService walletService) {
        this.walletService = walletService;
    }

    @Operation(summary = "Get your wallet and current balance")
    @GetMapping("/wallet")
    public WalletResponse wallet(Authentication auth) {
        return walletService.getWallet(auth.getName());
    }

    @Operation(summary = "Top up your wallet")
    @PostMapping("/wallet/top-up")
    @ResponseStatus(HttpStatus.CREATED)
    public TransactionResponse topUp(Authentication auth, @Valid @RequestBody TopUpRequest request) {
        return walletService.topUp(auth.getName(), request.amount());
    }

    @Operation(summary = "Your transaction history (newest first)")
    @GetMapping("/transactions")
    public PageResponse<TransactionResponse> history(Authentication auth,
                                                     @RequestParam(defaultValue = "0") int page,
                                                     @RequestParam(defaultValue = "20") int size) {
        return walletService.history(auth.getName(), page, size);
    }
}
