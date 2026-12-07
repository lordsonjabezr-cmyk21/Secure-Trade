package com.securetrade.trade.service;

import com.securetrade.holding.domain.AssetHolding;
import com.securetrade.holding.domain.AssetHoldingTransaction;
import com.securetrade.holding.domain.AssetHoldingTransactionType;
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
import com.securetrade.trade.domain.AccountingAccountType;
import com.securetrade.trade.domain.AccountingCategory;
import com.securetrade.trade.domain.AccountingEntrySide;
import com.securetrade.trade.domain.AccountingJournalEntry;
import com.securetrade.trade.domain.Trade;
import com.securetrade.trade.repository.AccountingJournalEntryRepository;
import com.securetrade.trade.repository.MatchingJobRepository;
import com.securetrade.trade.repository.TradeExecutionRepository;
import com.securetrade.trade.repository.TradeRepository;
import com.securetrade.wallet.domain.Wallet;
import com.securetrade.wallet.domain.WalletTransaction;
import com.securetrade.wallet.domain.WalletTransactionType;
import com.securetrade.wallet.repository.WalletRepository;
import com.securetrade.wallet.repository.WalletTransactionRepository;
import com.securetrade.wallet.service.WalletService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "securetrade.trading.scheduling-enabled=false")
class TradeConcurrencyAndDeadlockIntegrationTests extends AbstractPostgresIntegrationTest {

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
    private MatchingJobRepository matchingJobRepository;

    @Autowired
    private TradeRepository tradeRepository;

    @Autowired
    private TradeExecutionRepository tradeExecutionRepository;

    @Autowired
    private AccountingJournalEntryRepository journalEntryRepository;

    @BeforeEach
    @AfterEach
    void cleanDb() {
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

    private User createUser(String email, String usdDeposit) {
        User u = new User(email, passwordEncoder.encode("SecureTrade@123"), email);
        u = userRepository.saveAndFlush(u);
        walletService.provisionDefaultWallet(u);
        if (new BigDecimal(usdDeposit).compareTo(BigDecimal.ZERO) > 0) {
            walletService.deposit(u.getId(), "USD", new BigDecimal(usdDeposit), "dep-" + email, "Deposit");
        }
        return u;
    }

    private User createAdmin(String email) {
        User admin = new User(email, passwordEncoder.encode("SecureTrade@123"), "Admin");
        admin.changeRole(UserRole.ADMIN);
        admin = userRepository.saveAndFlush(admin);
        walletService.provisionDefaultWallet(admin);
        return admin;
    }

    private void assertConservationAndOrderInvariants() {
        List<Order> orders = orderRepository.findAll();
        for (Order o : orders) {
            assertTrue(o.getFilledQuantity().compareTo(BigDecimal.ZERO) >= 0);
            assertTrue(o.getFilledQuantity().compareTo(o.getQuantity()) <= 0);
            if (o.getOrderType() == OrderType.MARKET) {
                assertTrue(o.getStatus() == OrderStatus.FILLED || o.getStatus() == OrderStatus.CANCELLED);
            }
        }

        List<Trade> trades = tradeRepository.findAll();
        List<AccountingJournalEntry> journal = journalEntryRepository.findAll();

        BigDecimal feeRevenue = journal.stream()
                .filter(j -> j.getAccountType() == AccountingAccountType.PLATFORM_FEE_REVENUE
                        && j.getEntrySide() == AccountingEntrySide.CREDIT)
                .map(AccountingJournalEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal tradeFeeSum = trades.stream()
                .map(t -> t.getBuyerFeeAmount().add(t.getSellerFeeAmount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, tradeFeeSum.compareTo(feeRevenue));

        BigDecimal netDeposits = BigDecimal.ZERO;
        BigDecimal walletTotals = BigDecimal.ZERO;
        for (Wallet w : walletRepository.findAll()) {
            assertTrue(w.getAvailableBalance().compareTo(BigDecimal.ZERO) >= 0);
            assertTrue(w.getReservedBalance().compareTo(BigDecimal.ZERO) >= 0);
            walletTotals = walletTotals.add(w.getAvailableBalance()).add(w.getReservedBalance());
            for (WalletTransaction tx : walletTransactionRepository
                    .findByWalletIdOrderByCreatedAtDescIdDesc(w.getId(), PageRequest.of(0, 5000)).getContent()) {
                if (tx.getTransactionType() == WalletTransactionType.DEPOSIT) {
                    netDeposits = netDeposits.add(tx.getAmount());
                } else if (tx.getTransactionType() == WalletTransactionType.WITHDRAWAL) {
                    netDeposits = netDeposits.subtract(tx.getAmount());
                }
            }
        }
        assertEquals(0, netDeposits.compareTo(walletTotals.add(feeRevenue)));

        BigDecimal assetCredits = BigDecimal.ZERO;
        BigDecimal holdingTotals = BigDecimal.ZERO;
        for (AssetHolding h : assetHoldingRepository.findAll()) {
            assertTrue(h.getAvailableQuantity().compareTo(BigDecimal.ZERO) >= 0);
            assertTrue(h.getReservedQuantity().compareTo(BigDecimal.ZERO) >= 0);
            holdingTotals = holdingTotals.add(h.getAvailableQuantity()).add(h.getReservedQuantity());
            for (AssetHoldingTransaction tx : assetHoldingTransactionRepository
                    .findByHoldingIdOrderByCreatedAtDescIdDesc(h.getId(), PageRequest.of(0, 5000)).getContent()) {
                if (tx.getTransactionType() == AssetHoldingTransactionType.CREDIT) {
                    assetCredits = assetCredits.add(tx.getQuantity());
                }
            }
        }
        assertEquals(0, assetCredits.compareTo(holdingTotals));

        BigDecimal principalDebits = journal.stream()
                .filter(j -> j.getCategory() == AccountingCategory.PRINCIPAL_SETTLEMENT && j.getEntrySide() == AccountingEntrySide.DEBIT)
                .map(AccountingJournalEntry::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal principalCredits = journal.stream()
                .filter(j -> j.getCategory() == AccountingCategory.PRINCIPAL_SETTLEMENT && j.getEntrySide() == AccountingEntrySide.CREDIT)
                .map(AccountingJournalEntry::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, principalDebits.compareTo(principalCredits));
    }

    @Test
    @DisplayName("Concurrent cross-asset and multi-user matching completes with zero deadlocks and exact conservation")
    void concurrentCrossAssetMatchingZeroDeadlocks() throws Exception {
        User admin = createAdmin("admin.conc@example.com");
        User userA = createUser("userA.conc@example.com", "20000.00");
        User userB = createUser("userB.conc@example.com", "20000.00");

        // Swapped roles across AAPL and MSFT sharing the exact same USD wallets (tests walletId ASC lock ordering!)
        assetHoldingService.adminCreditHolding(admin.getId(), userA.getId(), "AAPL", new BigDecimal("50"), "Seed A", "ca-1");
        assetHoldingService.adminCreditHolding(admin.getId(), userB.getId(), "MSFT", new BigDecimal("50"), "Seed B", "cb-1");

        int pairs = 6;
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < pairs; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                startGate.await();
                orderExecutionFacade.placeAndMatchOrder(
                        userA.getId(),
                        new PlaceOrderRequest("AAPL", OrderSide.SELL, OrderType.LIMIT, new BigDecimal("2"), new BigDecimal("100.00"), null),
                        "aapl-sell-" + idx
                );
                return null;
            }));
            futures.add(pool.submit(() -> {
                startGate.await();
                orderExecutionFacade.placeAndMatchOrder(
                        userB.getId(),
                        new PlaceOrderRequest("AAPL", OrderSide.BUY, OrderType.LIMIT, new BigDecimal("2"), new BigDecimal("100.00"), null),
                        "aapl-buy-" + idx
                );
                return null;
            }));
            futures.add(pool.submit(() -> {
                startGate.await();
                orderExecutionFacade.placeAndMatchOrder(
                        userB.getId(),
                        new PlaceOrderRequest("MSFT", OrderSide.SELL, OrderType.LIMIT, new BigDecimal("2"), new BigDecimal("150.00"), null),
                        "msft-sell-" + idx
                );
                return null;
            }));
            futures.add(pool.submit(() -> {
                startGate.await();
                orderExecutionFacade.placeAndMatchOrder(
                        userA.getId(),
                        new PlaceOrderRequest("MSFT", OrderSide.BUY, OrderType.LIMIT, new BigDecimal("2"), new BigDecimal("150.00"), null),
                        "msft-buy-" + idx
                );
                return null;
            }));
        }

        startGate.countDown();
        for (Future<?> f : futures) {
            f.get(30, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertEquals(pairs * 2, tradeRepository.count());
        assertConservationAndOrderInvariants();
    }

    @Test
    @DisplayName("Concurrent order cancellation vs taker matching race never corrupts reservations or double-fills")
    void concurrentCancelVsMatchingRace() throws Exception {
        User admin = createAdmin("admin.race@example.com");
        User seller = createUser("seller.race@example.com", "0.00");
        User buyer = createUser("buyer.race@example.com", "50000.00");
        assetHoldingService.adminCreditHolding(admin.getId(), seller.getId(), "AAPL", new BigDecimal("20"), "Seed", "race-seed");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        for (int round = 0; round < 5; round++) {
            OrderService.OrderSubmissionResult makerRes = orderExecutionFacade.placeAndMatchOrder(
                    seller.getId(),
                    new PlaceOrderRequest("AAPL", OrderSide.SELL, OrderType.LIMIT, new BigDecimal("2"), new BigDecimal("100.00"), null),
                    "race-sell-" + round
            );
            UUID makerId = makerRes.order().id();

            CountDownLatch gate = new CountDownLatch(1);
            int finalRound = round;
            Future<?> cancelFuture = pool.submit(() -> {
                gate.await();
                try {
                    orderService.cancelOrder(seller.getId(), makerId, "Concurrent cancel");
                } catch (Exception expectedWhenAlreadyFilled) {
                    // Acceptable when matching wins the lock first
                }
                return null;
            });
            Future<?> matchFuture = pool.submit(() -> {
                gate.await();
                orderExecutionFacade.placeAndMatchOrder(
                        buyer.getId(),
                        new PlaceOrderRequest("AAPL", OrderSide.BUY, OrderType.LIMIT, new BigDecimal("2"), new BigDecimal("100.00"), null),
                        "race-buy-" + finalRound
                );
                return null;
            });

            gate.countDown();
            cancelFuture.get(15, TimeUnit.SECONDS);
            matchFuture.get(15, TimeUnit.SECONDS);

            Order makerFinal = orderRepository.findById(makerId).orElseThrow();
            assertTrue(makerFinal.getStatus() == OrderStatus.FILLED || makerFinal.getStatus() == OrderStatus.CANCELLED);
        }
        pool.shutdown();

        assertConservationAndOrderInvariants();
    }
}
