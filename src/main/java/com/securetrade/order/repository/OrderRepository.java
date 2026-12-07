package com.securetrade.order.repository;

import com.securetrade.order.domain.Order;
import com.securetrade.order.domain.OrderSide;
import com.securetrade.order.domain.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    @EntityGraph(attributePaths = {"asset"})
    Optional<Order> findByUserIdAndIdempotencyKey(UUID userId, String idempotencyKey);

    @EntityGraph(attributePaths = {"asset"})
    Optional<Order> findByIdAndUserId(UUID id, UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id AND o.user.id = :userId")
    Optional<Order> findByIdAndUserIdForUpdate(
            @Param("id") UUID id,
            @Param("userId") UUID userId
    );

    @EntityGraph(attributePaths = {"asset"})
    @Query("""
            SELECT o FROM Order o
            WHERE o.user.id = :userId
              AND (:status IS NULL OR o.status = :status)
              AND (:side IS NULL OR o.side = :side)
              AND (:assetSymbol IS NULL OR UPPER(o.asset.symbol) = :assetSymbol)
            ORDER BY o.createdAt DESC, o.id DESC
            """)
    Page<Order> findFilteredUserOrders(
            @Param("userId") UUID userId,
            @Param("status") OrderStatus status,
            @Param("side") OrderSide side,
            @Param("assetSymbol") String assetSymbol,
            Pageable pageable
    );
}
