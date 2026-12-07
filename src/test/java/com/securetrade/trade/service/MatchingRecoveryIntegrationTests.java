package com.securetrade.trade.service;

import com.securetrade.holding.repository.AssetHoldingRepository;
import com.securetrade.holding.repository.AssetHoldingTransactionRepository;
import com.securetrade.holding.service.AssetHoldingService;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.domain.UserRole;
import com.securetrade.identity.repository.UserRepository;
import com.securetrade.order.api.dto.PlaceOrderRequest;
import com.securetrade.order.domain.Order;
import com.securetrade.order.domain.OrderSide;
import com.securetrade.order.domain.OrderStatus;
import com.securetrade.order.domain.OrderType;
import com.securetrade.order.repository.OrderRepository;
import com.securetrade.order.repository.OrderStatusHistoryRepository;
import com.securetrade.order.service.OrderService;
import com.securetrade.support.AbstractPostgresIntegrationTest;
import com.securetrade.trade.domain.MatchingJob;
import com.securetrade.trade.domain.MatchingJobStatus;
import com.securetrade.trade.repository.AccountingJournalEntryRepository;
import com.securetrade.trade.repository.MatchingJobRepository;
import com.securetrade.trade.repository.TradeExecutionRepository;
import com.securetrade.trade.repository.TradeRepository;
import com.securetrade.wallet.domain.Wallet;
import com.securetrade.wallet.repository.WalletRepository;
import com.securetrade.wallet.repository.WalletTransactionRepository;
import com.securetrade.wallet.service.WalletService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = "securetrade.trading.scheduling-enabled=false")
class MatchingRecoveryIntegrationTests extends AbstractPostgresIntegrationTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private WalletService walletService;

    @Autowired
    private WalletRepository walletRepository;

    @Autowired
    private WalletTransactionRepository walletTransactionRepository;

    @Autowired
    private AssetHoldingService assetHoldingService;

    @Autowired
    private AssetHoldingRepository assetHoldingRepository;

    @Autowired
    private AssetHoldingTransactionRepository assetHoldingTransactionRepository;

    @Autowired
    private OrderService orderService;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderStatusHistoryRepository orderStatusHistoryRepository;

    @Autowired
    private OrderExecutionFacade orderExecutionFacade;

    @Autowired
    private MatchingEngineService matchingEngineService;

    @Autowired
    private MatchingRecoveryService matchingRecoveryService;

    @Autowired
    private MatchingJobRepository matchingJobRepository;

    @Autowired
    private TradeRepository tradeRepository;

    @Autowired
    private TradeExecutionRepository tradeExecutionRepository;

    @Autowired
    private AccountingJournalEntryRepository journalEntryRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoSpyBean
    private TradeSettlementService tradeSettlementService;

    @BeforeEach
    @AfterEach
    void cleanDb() {
        reset(tradeSettlementService);
        journalEntryRepository.deleteAllInBatch();
        tradeExecutionRepository.deleteAllInBatch();
        tradeRepository.deleteAllInBatch();
        matchingJobRepository.deleteAllInBatch();
        orderStatusHistoryRepository.deleteAllInBatch();
        orderRepository.deleteAllInBatch();
        assetHoldingTransactionRepository.deleteAllInBatch();
        assetHoldingRepository.deleteAllInBatch();
        walletTransactionRepository.deleteAllInBatch();
        walletRepository.deleteAllInBatch();
        userRepository.deleteAllInBatch();
    }

    private User createFundedUser(String email, String usd) {
        User u = new User(email, passwordEncoder.encode("SecureTrade@123"), email);
        u = userRepository.saveAndFlush(u);
        walletService.provisionDefaultWallet(u);
        if (new BigDecimal(usd).compareTo(BigDecimal.ZERO) > 0) {
            walletService.deposit(u.getId(), "USD", new BigDecimal(usd), "dep-" + email, "Deposit");
        }
        return u;
    }

    private User createAdmin(String email) {
        User a = new User(email, passwordEncoder.encode("SecureTrade@123"), "Admin");
        a.changeRole(UserRole.ADMIN);
        a = userRepository.saveAndFlush(a);
        walletService.provisionDefaultWallet(a);
        return a;
    }

    @Test
    @DisplayName("Settlement rollback preserves reserved balances, records RETRY_WAIT, recovers cleanly, and ignores duplicate runs")
    void settlementRollbackRetryRecoveryAndDuplicatePrevention() {
        User admin = createAdmin("admin.rec@example.com");
        User seller = createFundedUser("seller.rec@example.com", "0.00");
        User buyer = createFundedUser("buyer.rec@example.com", "1000.00");
        assetHoldingService.adminCreditHolding(admin.getId(), seller.getId(), "AAPL", new BigDecimal("5.0000"), "Seed", "rec-seed");

        orderExecutionFacade.placeAndMatchOrder(
                seller.getId(),
                new PlaceOrderRequest("AAPL", OrderSide.SELL, OrderType.LIMIT, new BigDecimal("2"), new BigDecimal("100.00"), null),
                "rec-sell-1"
        );

        // Simulate transient settlement DB failure on first immediate matching attempt
        doThrow(new RuntimeException("Simulated transient settlement outage"))
                .when(tradeSettlementService)
                .settleTrade(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), anyInt(), anyInt());

        OrderService.OrderSubmissionResult buyResult = orderExecutionFacade.placeAndMatchOrder(
                buyer.getId(),
                new PlaceOrderRequest("AAPL", OrderSide.BUY, OrderType.LIMIT, new BigDecimal("2"), new BigDecimal("100.00"), null),
                "rec-buy-1"
        );
        UUID buyOrderId = buyResult.order().id();

        // Order stayed OPEN with reservation intact; zero partial trades; job marked RETRY_WAIT
        Order orderAfterFailure = orderRepository.findById(buyOrderId).orElseThrow();
        assertEquals(OrderStatus.OPEN, orderAfterFailure.getStatus());
        assertEquals(0, tradeRepository.count());
        assertEquals(0, journalEntryRepository.count());

        MatchingJob jobAfterFailure = matchingJobRepository.findByOrderId(buyOrderId).orElseThrow();
        assertEquals(MatchingJobStatus.RETRY_WAIT, jobAfterFailure.getStatus());
        assertEquals(1, jobAfterFailure.getAttemptCount());

        // Clear fault and make retry immediately due -> recovery succeeds once and prevents duplicates
        reset(tradeSettlementService);
        jdbcTemplate.update(
                "UPDATE matching_jobs SET next_attempt_at = ? WHERE order_id = ?",
                OffsetDateTime.now().minusSeconds(5),
                buyOrderId
        );

        int recovered = matchingRecoveryService.recoverDueJobs();
        assertEquals(1, recovered);
        assertEquals(1, tradeRepository.count());
        assertEquals(OrderStatus.FILLED, orderRepository.findById(buyOrderId).orElseThrow().getStatus());
        assertEquals(MatchingJobStatus.COMPLETED, matchingJobRepository.findByOrderId(buyOrderId).orElseThrow().getStatus());

        Wallet sellerWallet = walletRepository.findByUserIdAndCurrency(seller.getId(), "USD").orElseThrow();
        assertEquals(0, new BigDecimal("199.8000").compareTo(sellerWallet.getAvailableBalance())); // 200 - 0.20 fee

        // Re-running matching job must be a strict no-op (no duplicate trade)
        assertFalse(matchingEngineService.processMatchingJob(buyOrderId));
        assertEquals(1, tradeRepository.count());
    }

    @Test
    @DisplayName("Abandoned stale PROCESSING job is automatically recovered without re-placing orders")
    void recoversAbandonedStaleProcessingJob() {
        User admin = createAdmin("admin.stale@example.com");
        User seller = createFundedUser("seller.stale@example.com", "0.00");
        User buyer = createFundedUser("buyer.stale@example.com", "1000.00");
        assetHoldingService.adminCreditHolding(admin.getId(), seller.getId(), "AAPL", new BigDecimal("5.0000"), "Seed", "stale-seed");

        orderExecutionFacade.placeAndMatchOrder(
                seller.getId(),
                new PlaceOrderRequest("AAPL", OrderSide.SELL, OrderType.LIMIT, new BigDecimal("3"), new BigDecimal("100.00"), null),
                "stale-sell-1"
        );

        // Place BUY directly via OrderService without facade so MatchingJob remains PENDING, then simulate worker crash in PROCESSING
        OrderService.OrderSubmissionResult placed = orderService.placeOrder(
                buyer.getId(),
                new PlaceOrderRequest("AAPL", OrderSide.BUY, OrderType.LIMIT, new BigDecimal("3"), new BigDecimal("100.00"), null),
                "stale-buy-1"
        );
        UUID buyOrderId = placed.order().id();

        jdbcTemplate.update(
                "UPDATE matching_jobs SET status = 'PROCESSING', locked_at = ?, attempt_count = 1 WHERE order_id = ?",
                OffsetDateTime.now().minusMinutes(5),
                buyOrderId
        );

        int recovered = matchingRecoveryService.recoverDueJobs();
        assertEquals(1, recovered);
        assertEquals(1, tradeRepository.count());
        assertEquals(OrderStatus.FILLED, orderRepository.findById(buyOrderId).orElseThrow().getStatus());
        assertEquals(MatchingJobStatus.COMPLETED, matchingJobRepository.findByOrderId(buyOrderId).orElseThrow().getStatus());
    }
}
