package com.paywallet;

import com.paywallet.dto.Dtos.RegisterRequest;
import com.paywallet.dto.Dtos.TransactionResponse;
import com.paywallet.dto.Dtos.TransferRequest;
import com.paywallet.exception.ApiExceptions.InsufficientFundsException;
import com.paywallet.service.AuthService;
import com.paywallet.service.TransferService;
import com.paywallet.service.WalletService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Proves the money-safety guarantees under real concurrency. */
@SpringBootTest
class TransferConcurrencyTest {

    private static final int THREADS = 8;

    @Autowired
    AuthService authService;
    @Autowired
    WalletService walletService;
    @Autowired
    TransferService transferService;

    @Test
    void sameIdempotencyKeyFiredConcurrentlyMovesMoneyOnce() throws Exception {
        String alice = newUser(), bob = newUser();
        walletService.topUp(alice, new BigDecimal("100.00"));
        String key = UUID.randomUUID().toString();
        TransferRequest request = new TransferRequest(bob, new BigDecimal("10.00"));

        List<Callable<TransactionResponse>> tasks = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            tasks.add(() -> transferService.transfer(alice, request, key));
        }
        List<TransactionResponse> results = runAll(tasks);

        Set<Long> distinctIds = new HashSet<>();
        results.forEach(r -> distinctIds.add(r.id()));
        assertEquals(1, distinctIds.size(), "every retry must resolve to the same ledger entry");
        assertEquals(0, new BigDecimal("90.00").compareTo(walletService.getWallet(alice).balance()));
        assertEquals(0, new BigDecimal("10.00").compareTo(walletService.getWallet(bob).balance()));
    }

    @Test
    void concurrentTransfersNeverOverdraw() throws Exception {
        String alice = newUser(), bob = newUser();
        walletService.topUp(alice, new BigDecimal("100.00"));
        TransferRequest request = new TransferRequest(bob, new BigDecimal("10.00"));

        // 20 distinct payments of 10.00 against a balance of 100.00 -> exactly 10 may succeed.
        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            tasks.add(() -> {
                try {
                    transferService.transfer(alice, request, UUID.randomUUID().toString());
                    return true;
                } catch (InsufficientFundsException e) {
                    return false;
                }
            });
        }
        long succeeded = runAll(tasks).stream().filter(Boolean::booleanValue).count();

        assertEquals(10, succeeded);
        assertEquals(0, BigDecimal.ZERO.compareTo(walletService.getWallet(alice).balance()));
        assertEquals(0, new BigDecimal("100.00").compareTo(walletService.getWallet(bob).balance()));
    }

    @Test
    void opposingTransfersDoNotDeadlockAndConserveTotalMoney() throws Exception {
        String alice = newUser(), bob = newUser();
        walletService.topUp(alice, new BigDecimal("100.00"));
        walletService.topUp(bob, new BigDecimal("100.00"));

        List<Callable<TransactionResponse>> tasks = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            tasks.add(() -> transferService.transfer(alice, new TransferRequest(bob, new BigDecimal("5.00")),
                    UUID.randomUUID().toString()));
            tasks.add(() -> transferService.transfer(bob, new TransferRequest(alice, new BigDecimal("5.00")),
                    UUID.randomUUID().toString()));
        }
        runAll(tasks);

        BigDecimal total = walletService.getWallet(alice).balance().add(walletService.getWallet(bob).balance());
        assertEquals(0, new BigDecimal("200.00").compareTo(total));
    }

    // ---------- helpers ----------

    private String newUser() {
        String email = "user-" + UUID.randomUUID() + "@example.com";
        authService.register(new RegisterRequest("Test User", email, "password123"));
        return email;
    }

    private <T> List<T> runAll(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            List<Future<T>> futures = pool.invokeAll(tasks);
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) {
                results.add(f.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
