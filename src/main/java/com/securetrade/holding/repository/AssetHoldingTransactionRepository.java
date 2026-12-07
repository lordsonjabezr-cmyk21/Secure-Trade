package com.securetrade.holding.repository;

import com.securetrade.holding.domain.AssetHoldingTransaction;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface AssetHoldingTransactionRepository extends JpaRepository<AssetHoldingTransaction, UUID> {

    Optional<AssetHoldingTransaction> findByHoldingIdAndIdempotencyKey(UUID holdingId, String idempotencyKey);

    Page<AssetHoldingTransaction> findByHoldingIdOrderByCreatedAtDescIdDesc(UUID holdingId, Pageable pageable);
}
