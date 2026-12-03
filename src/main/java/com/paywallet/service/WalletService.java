package com.paywallet.service;

import com.paywallet.dto.Dtos.PageResponse;
import com.paywallet.dto.Dtos.TransactionResponse;
import com.paywallet.dto.Dtos.WalletResponse;
import com.paywallet.exception.ApiExceptions.ResourceNotFoundException;
import com.paywallet.model.TransactionType;
import com.paywallet.model.Wallet;
import com.paywallet.model.WalletTransaction;
import com.paywallet.repository.TransactionRepository;
import com.paywallet.repository.WalletRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Service
public class WalletService {

    private static final int MAX_PAGE_SIZE = 100;

    private final WalletRepository walletRepository;
    private final TransactionRepository transactionRepository;

    public WalletService(WalletRepository walletRepository, TransactionRepository transactionRepository) {
        this.walletRepository = walletRepository;
        this.transactionRepository = transactionRepository;
    }

    @Transactional(readOnly = true)
    public WalletResponse getWallet(String email) {
        Wallet wallet = findWallet(email);
        return new WalletResponse(wallet.getId(), wallet.getUser().getEmail(), wallet.getBalance());
    }

    /** Adds money to the caller's wallet. The wallet row is locked so concurrent top-ups don't lose updates. */
    @Transactional
    public TransactionResponse topUp(String email, BigDecimal amount) {
        Wallet wallet = walletRepository.findByIdForUpdate(findWallet(email).getId())
                .orElseThrow(() -> new ResourceNotFoundException("Wallet not found"));
        BigDecimal value = amount.setScale(2, RoundingMode.HALF_UP);
        wallet.setBalance(wallet.getBalance().add(value));
        WalletTransaction tx = transactionRepository.save(
                new WalletTransaction(TransactionType.TOP_UP, null, wallet, value, null));
        return TransactionResponse.from(tx);
    }

    @Transactional(readOnly = true)
    public PageResponse<TransactionResponse> history(String email, int page, int size) {
        Wallet wallet = findWallet(email);
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE),
                Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        Page<WalletTransaction> result = transactionRepository.findHistory(wallet.getId(), pageable);
        return new PageResponse<>(
                result.getContent().stream().map(TransactionResponse::from).toList(),
                result.getNumber(), result.getSize(), result.getTotalElements(), result.getTotalPages());
    }

    private Wallet findWallet(String email) {
        return walletRepository.findByUserEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("Wallet not found"));
    }
}
