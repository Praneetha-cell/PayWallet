package com.paywallet.model;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A ledger entry. The unique constraint on (from_wallet_id, idempotency_key) is the
 * database-level safety net that guarantees a retried request can never create a second payment.
 */
@Entity
@Table(name = "wallet_transactions",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_tx_sender_idempotency",
                columnNames = {"from_wallet_id", "idempotency_key"}))
public class WalletTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TransactionType type;

    /** Null for top-ups. */
    @ManyToOne
    @JoinColumn(name = "from_wallet_id")
    private Wallet fromWallet;

    @ManyToOne(optional = false)
    @JoinColumn(name = "to_wallet_id", nullable = false)
    private Wallet toWallet;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "idempotency_key", length = 64)
    private String idempotencyKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected WalletTransaction() {
    }

    public WalletTransaction(TransactionType type, Wallet fromWallet, Wallet toWallet,
                             BigDecimal amount, String idempotencyKey) {
        this.type = type;
        this.fromWallet = fromWallet;
        this.toWallet = toWallet;
        this.amount = amount;
        this.idempotencyKey = idempotencyKey;
    }

    public Long getId() { return id; }
    public TransactionType getType() { return type; }
    public Wallet getFromWallet() { return fromWallet; }
    public Wallet getToWallet() { return toWallet; }
    public BigDecimal getAmount() { return amount; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public Instant getCreatedAt() { return createdAt; }
}
