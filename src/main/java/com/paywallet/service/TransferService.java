package com.paywallet.service;

import com.paywallet.dto.Dtos.TransactionResponse;
import com.paywallet.dto.Dtos.TransferRequest;
import com.paywallet.exception.ApiExceptions.*;
import com.paywallet.model.TransactionType;
import com.paywallet.model.Wallet;
import com.paywallet.model.WalletTransaction;
import com.paywallet.repository.TransactionRepository;
import com.paywallet.repository.WalletRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

/**
 * Money transfers.
 *
 * <ul>
 *   <li><b>ACID</b>: debit, credit and ledger entry happen in one database transaction.</li>
 *   <li><b>No lost updates / no overdraft</b>: both wallets are locked with SELECT ... FOR UPDATE,
 *       always in ascending id order so two opposite transfers can't deadlock.</li>
 *   <li><b>Idempotency</b>: each transfer carries a client-generated key. A retry with the same key
 *       returns the original result instead of paying twice. A unique (sender, key) constraint
 *       backs this up if two identical requests race.</li>
 * </ul>
 */
@Service
public class TransferService {

    private static final int MAX_KEY_LENGTH = 64;

    private final WalletRepository walletRepository;
    private final TransactionRepository transactionRepository;
    private final TransactionTemplate txTemplate;

    public TransferService(WalletRepository walletRepository, TransactionRepository transactionRepository,
                           PlatformTransactionManager transactionManager) {
        this.walletRepository = walletRepository;
        this.transactionRepository = transactionRepository;
        this.txTemplate = new TransactionTemplate(transactionManager);
        // READ_COMMITTED so a re-check after acquiring the lock sees a concurrently committed duplicate.
        this.txTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public TransactionResponse transfer(String senderEmail, TransferRequest request, String idempotencyKey) {
        String key = validateKey(idempotencyKey);
        try {
            return txTemplate.execute(status -> doTransfer(senderEmail, request, key));
        } catch (DataIntegrityViolationException e) {
            // An identical request with the same key committed first; our attempt was rolled back.
            // Return that original result so the caller sees a normal idempotent replay.
            TransactionResponse replay = txTemplate.execute(status -> {
                Wallet sender = findWallet(senderEmail);
                return transactionRepository.findByFromWalletIdAndIdempotencyKey(sender.getId(), key)
                        .map(existing -> TransactionResponse.from(ensureSameRequest(existing, request)))
                        .orElse(null);
            });
            if (replay == null) {
                throw e;
            }
            return replay;
        }
    }

    private TransactionResponse doTransfer(String senderEmail, TransferRequest request, String key) {
        Wallet senderRef = findWallet(senderEmail);

        // Fast path: this key was already processed -> return the original result.
        Optional<WalletTransaction> existing =
                transactionRepository.findByFromWalletIdAndIdempotencyKey(senderRef.getId(), key);
        if (existing.isPresent()) {
            return TransactionResponse.from(ensureSameRequest(existing.get(), request));
        }

        String toEmail = AuthService.normalize(request.toEmail());
        Wallet recipientRef = walletRepository.findByUserEmail(toEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Recipient not found"));
        if (recipientRef.getId().equals(senderRef.getId())) {
            throw new InvalidRequestException("You cannot transfer money to yourself");
        }

        // Lock both wallets in a consistent order to avoid deadlocks.
        Long firstId = Math.min(senderRef.getId(), recipientRef.getId());
        Long secondId = Math.max(senderRef.getId(), recipientRef.getId());
        Wallet first = lock(firstId);
        Wallet second = lock(secondId);
        Wallet from = first.getId().equals(senderRef.getId()) ? first : second;
        Wallet to = from == first ? second : first;

        // Re-check now that we hold the locks (a concurrent identical request may have just committed).
        existing = transactionRepository.findByFromWalletIdAndIdempotencyKey(from.getId(), key);
        if (existing.isPresent()) {
            return TransactionResponse.from(ensureSameRequest(existing.get(), request));
        }

        BigDecimal amount = request.amount().setScale(2, RoundingMode.HALF_UP);
        if (from.getBalance().compareTo(amount) < 0) {
            throw new InsufficientFundsException("Insufficient balance");
        }

        from.setBalance(from.getBalance().subtract(amount));
        to.setBalance(to.getBalance().add(amount));

        WalletTransaction tx = transactionRepository.saveAndFlush(
                new WalletTransaction(TransactionType.TRANSFER, from, to, amount, key));
        return TransactionResponse.from(tx);
    }

    /** Reusing a key for a *different* payment is a client bug; reject it rather than silently replay. */
    private WalletTransaction ensureSameRequest(WalletTransaction existing, TransferRequest request) {
        boolean sameRecipient = existing.getToWallet().getUser().getEmail()
                .equals(AuthService.normalize(request.toEmail()));
        boolean sameAmount = existing.getAmount().compareTo(request.amount()) == 0;
        if (!sameRecipient || !sameAmount) {
            throw new ConflictException("Idempotency-Key was already used with a different request");
        }
        return existing;
    }

    private Wallet findWallet(String email) {
        return walletRepository.findByUserEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("Wallet not found"));
    }

    private Wallet lock(Long walletId) {
        return walletRepository.findByIdForUpdate(walletId)
                .orElseThrow(() -> new ResourceNotFoundException("Wallet not found"));
    }

    private String validateKey(String key) {
        if (key == null || key.isBlank()) {
            throw new InvalidRequestException("Idempotency-Key header is required");
        }
        String trimmed = key.trim();
        if (trimmed.length() > MAX_KEY_LENGTH) {
            throw new InvalidRequestException("Idempotency-Key must be at most " + MAX_KEY_LENGTH + " characters");
        }
        return trimmed;
    }
}
