package com.securetrade.trade.service;

import com.securetrade.config.TradingProperties;
import com.securetrade.trade.repository.MatchingJobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Periodically scans durable matching outbox jobs and safely recovers pending,
 * backoff-eligible retry, and abandoned stale PROCESSING jobs.
 */
@Service
public class MatchingRecoveryService {

    private static final Logger log = LoggerFactory.getLogger(MatchingRecoveryService.class);
    private static final int BATCH_SIZE = 50;

    private final MatchingJobRepository matchingJobRepository;
    private final MatchingEngineService matchingEngineService;
    private final TradingProperties tradingProperties;

    public MatchingRecoveryService(
            MatchingJobRepository matchingJobRepository,
            MatchingEngineService matchingEngineService,
            TradingProperties tradingProperties
    ) {
        this.matchingJobRepository = matchingJobRepository;
        this.matchingEngineService = matchingEngineService;
        this.tradingProperties = tradingProperties;
    }

    @Scheduled(fixedDelayString = "${securetrade.trading.matching-recovery-delay-ms:5000}")
    public void scheduledRecovery() {
        recoverDueJobs();
    }

    public int recoverDueJobs() {
        OffsetDateTime now = OffsetDateTime.now();
        OffsetDateTime staleCutoff = now.minusSeconds(tradingProperties.matchingStaleSeconds());
        List<UUID> recoverableOrderIds = matchingJobRepository.findRecoverableOrderIds(
                now,
                staleCutoff,
                PageRequest.of(0, BATCH_SIZE)
        );

        int processedCount = 0;
        for (UUID orderId : recoverableOrderIds) {
            if (recoverSingleJob(orderId)) {
                processedCount++;
            }
        }
        return processedCount;
    }

    public boolean recoverSingleJob(UUID orderId) {
        try {
            return matchingEngineService.processMatchingJob(orderId);
        } catch (RuntimeException ex) {
            log.warn("Matching recovery failed for order {}: {}", orderId, ex.getMessage());
            matchingEngineService.recordMatchingFailure(orderId, ex);
            return false;
        }
    }
}
