package com.securetrade.order.repository;

import com.securetrade.order.domain.Order;
import com.securetrade.order.domain.OrderSide;
import com.securetrade.order.domain.OrderStatus;
import com.securetrade.order.domain.OrderType;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    record OrderMatchSnapshot(
            UUID userId,
            OrderSide side,
            OrderType orderType,
            BigDecimal limitPrice,
            OrderStatus status,
            BigDecimal remainingQuantity
    ) {
        public boolean isCancellable() {
            return status == OrderStatus.PENDING
                    || status == OrderStatus.OPEN
                    || status == OrderStatus.PARTIALLY_FILLED;
        }
    }

    @Query("""
            SELECT new com.securetrade.order.repository.OrderRepository$OrderMatchSnapshot(
                o.user.id, o.side, o.orderType, o.limitPrice, o.status, o.quantity - o.filledQuantity
            )
            FROM Order o WHERE o.id = :id
            """)
    Optional<OrderMatchSnapshot> findOrderMatchSnapshotById(@Param("id") UUID id);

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

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id IN :ids ORDER BY o.id ASC")
    List<Order> findAllByIdInForUpdateOrderByIdAsc(@Param("ids") List<UUID> ids);

    @Query("""
            SELECT o.id FROM Order o
            WHERE o.asset.id = :assetId
              AND o.side = com.securetrade.order.domain.OrderSide.SELL
              AND o.orderType = com.securetrade.order.domain.OrderType.LIMIT
              AND o.status IN (com.securetrade.order.domain.OrderStatus.OPEN, com.securetrade.order.domain.OrderStatus.PARTIALLY_FILLED)
              AND o.user.id <> :takerUserId
              AND (:maxLimitPrice IS NULL OR o.limitPrice <= :maxLimitPrice)
              AND o.filledQuantity < o.quantity
            ORDER BY o.limitPrice ASC, o.createdAt ASC, o.id ASC
            """)
    List<UUID> findMatchingSellOrderIds(
            @Param("assetId") UUID assetId,
            @Param("takerUserId") UUID takerUserId,
            @Param("maxLimitPrice") BigDecimal maxLimitPrice
    );

    @Query("""
            SELECT o.id FROM Order o
            WHERE o.asset.id = :assetId
              AND o.side = com.securetrade.order.domain.OrderSide.BUY
              AND o.orderType = com.securetrade.order.domain.OrderType.LIMIT
              AND o.status IN (com.securetrade.order.domain.OrderStatus.OPEN, com.securetrade.order.domain.OrderStatus.PARTIALLY_FILLED)
              AND o.user.id <> :takerUserId
              AND (:minLimitPrice IS NULL OR o.limitPrice >= :minLimitPrice)
              AND o.filledQuantity < o.quantity
            ORDER BY o.limitPrice DESC, o.createdAt ASC, o.id ASC
            """)
    List<UUID> findMatchingBuyOrderIds(
            @Param("assetId") UUID assetId,
            @Param("takerUserId") UUID takerUserId,
            @Param("minLimitPrice") BigDecimal minLimitPrice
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
