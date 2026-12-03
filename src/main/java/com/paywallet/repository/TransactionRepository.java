package com.paywallet.repository;

import com.paywallet.model.WalletTransaction;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface TransactionRepository extends JpaRepository<WalletTransaction, Long> {

    Optional<WalletTransaction> findByFromWalletIdAndIdempotencyKey(Long fromWalletId, String idempotencyKey);

    @Query("select t from WalletTransaction t where t.fromWallet.id = :walletId or t.toWallet.id = :walletId")
    Page<WalletTransaction> findHistory(@Param("walletId") Long walletId, Pageable pageable);
}
