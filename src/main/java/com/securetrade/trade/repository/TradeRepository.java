package com.securetrade.trade.repository;

import com.securetrade.trade.domain.Trade;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface TradeRepository extends JpaRepository<Trade, UUID> {

    @EntityGraph(attributePaths = {"asset", "buyOrder", "sellOrder", "buyerUser", "sellerUser"})
    @Query("""
            SELECT t FROM Trade t
            WHERE (t.buyerUser.id = :userId OR t.sellerUser.id = :userId)
              AND (:assetSymbol IS NULL OR UPPER(t.asset.symbol) = :assetSymbol)
            ORDER BY t.executedAt DESC, t.id DESC
            """)
    Page<Trade> findUserTrades(
            @Param("userId") UUID userId,
            @Param("assetSymbol") String assetSymbol,
            Pageable pageable
    );

    @EntityGraph(attributePaths = {"asset", "buyOrder", "sellOrder", "buyerUser", "sellerUser"})
    @Query("""
            SELECT t FROM Trade t
            WHERE t.id = :tradeId
              AND (t.buyerUser.id = :userId OR t.sellerUser.id = :userId)
            """)
    Optional<Trade> findByIdAndParticipantUserId(
            @Param("tradeId") UUID tradeId,
            @Param("userId") UUID userId
    );
}
