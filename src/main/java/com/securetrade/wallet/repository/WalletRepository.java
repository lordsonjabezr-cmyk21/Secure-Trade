package com.securetrade.wallet.repository;

import com.securetrade.wallet.domain.Wallet;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WalletRepository extends JpaRepository<Wallet, UUID> {

    List<Wallet> findAllByUserIdOrderByCurrencyAsc(UUID userId);

    Optional<Wallet> findByUserIdAndCurrency(UUID userId, String currency);

    @Query("SELECT w.id FROM Wallet w WHERE w.user.id = :userId AND w.currency = :currency")
    Optional<UUID> findIdByUserIdAndCurrency(@Param("userId") UUID userId, @Param("currency") String currency);

    boolean existsByUserIdAndCurrency(UUID userId, String currency);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT w FROM Wallet w WHERE w.user.id = :userId AND w.currency = :currency")
    Optional<Wallet> findByUserIdAndCurrencyForUpdate(
            @Param("userId") UUID userId,
            @Param("currency") String currency
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT w FROM Wallet w WHERE w.id IN :ids ORDER BY w.id ASC")
    List<Wallet> findAllByIdInForUpdateOrderByIdAsc(@Param("ids") List<UUID> ids);
}
