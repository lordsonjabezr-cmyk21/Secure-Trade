package com.securetrade.trade.repository;

import com.securetrade.trade.domain.TradeExecution;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface TradeExecutionRepository extends JpaRepository<TradeExecution, UUID> {

    @EntityGraph(attributePaths = {"trade", "trade.asset"})
    List<TradeExecution> findByOrderIdOrderByExecutedAtAscIdAsc(UUID orderId);
}
