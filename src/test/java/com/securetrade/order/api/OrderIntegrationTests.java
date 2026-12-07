package com.securetrade.order.api;

import com.securetrade.asset.domain.Asset;
import com.securetrade.asset.repository.AssetRepository;
import com.securetrade.holding.domain.AssetHolding;
import com.securetrade.holding.domain.AssetHoldingTransaction;
import com.securetrade.holding.domain.AssetHoldingTransactionType;
import com.securetrade.holding.repository.AssetHoldingRepository;
import com.securetrade.holding.repository.AssetHoldingTransactionRepository;
import com.securetrade.holding.service.AssetHoldingService;
import com.securetrade.identity.api.LoginRequest;
import com.securetrade.identity.api.RegisterRequest;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.domain.UserRole;
import com.securetrade.identity.repository.UserRepository;
import com.securetrade.order.domain.Order;
import com.securetrade.order.domain.OrderStatus;
import com.securetrade.order.repository.OrderRepository;
import com.securetrade.order.repository.OrderStatusHistoryRepository;
import com.securetrade.order.service.OrderService;
import com.securetrade.security.JwtService;
import com.securetrade.support.AbstractPostgresIntegrationTest;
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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class OrderIntegrationTests extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private AssetRepository assetRepository;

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
    private MatchingJobRepository matchingJobRepository;

    @Autowired
    private TradeExecutionRepository tradeExecutionRepository;

    @Autowired
    private TradeRepository tradeRepository;

    @Autowired
    private AccountingJournalEntryRepository accountingJournalEntryRepository;

    @BeforeEach
    @AfterEach
    void cleanDb() {
        accountingJournalEntryRepository.deleteAllInBatch();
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

        // Ensure seeded assets remain active after any deactivation tests
        assetRepository.findAll().forEach(asset -> {
            if (!asset.isActive()) {
                asset.changeActiveStatus(true);
                assetRepository.saveAndFlush(asset);
            }
        });
    }

    private record UserSession(UUID userId, String token) {
    }

    private UserSession registerAndLogin(String email, String name) throws Exception {
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new RegisterRequest(email, "SecureTrade@123", name))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID id = UUID.fromString(objectMapper.readTree(reg.getResponse().getContentAsString()).get("id").asString());

        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, "SecureTrade@123"))))
                .andExpect(status().isOk())
                .andReturn();
        String token = objectMapper.readTree(login.getResponse().getContentAsString()).get("accessToken").asString();
        return new UserSession(id, token);
    }

    private UserSession createAdmin(String email) {
        User admin = new User(email, passwordEncoder.encode("SecureTrade@123"), "Admin User");
        admin.changeRole(UserRole.ADMIN);
        admin = userRepository.saveAndFlush(admin);
        walletService.provisionDefaultWallet(admin);
        return new UserSession(admin.getId(), jwtService.generateToken(admin));
    }

    private void assertWalletConsistent(UUID userId) {
        Wallet wallet = walletRepository.findByUserIdAndCurrency(userId, "USD").orElseThrow();
        List<WalletTransaction> txs = walletTransactionRepository
                .findByWalletIdOrderByCreatedAtDescIdDesc(wallet.getId(), PageRequest.of(0, 1000))
                .getContent();
        BigDecimal sumAvail = txs.stream().map(WalletTransaction::getAvailableDelta).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal sumRes = txs.stream().map(WalletTransaction::getReservedDelta).reduce(BigDecimal.ZERO, BigDecimal::add);

        assertEquals(0, wallet.getAvailableBalance().compareTo(sumAvail));
        assertEquals(0, wallet.getReservedBalance().compareTo(sumRes));
        assertTrue(wallet.getAvailableBalance().compareTo(BigDecimal.ZERO) >= 0);
        assertTrue(wallet.getReservedBalance().compareTo(BigDecimal.ZERO) >= 0);
    }

    private void assertHoldingConsistent(UUID userId, String symbol) {
        Asset asset = assetRepository.findBySymbolIgnoreCase(symbol).orElseThrow();
        AssetHolding holding = assetHoldingRepository.findByUserIdAndAssetId(userId, asset.getId()).orElseThrow();
        List<AssetHoldingTransaction> txs = assetHoldingTransactionRepository
                .findByHoldingIdOrderByCreatedAtDescIdDesc(holding.getId(), PageRequest.of(0, 1000))
                .getContent();
        BigDecimal sumAvail = txs.stream().map(AssetHoldingTransaction::getAvailableDelta).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal sumRes = txs.stream().map(AssetHoldingTransaction::getReservedDelta).reduce(BigDecimal.ZERO, BigDecimal::add);

        assertEquals(0, holding.getAvailableQuantity().compareTo(sumAvail));
        assertEquals(0, holding.getReservedQuantity().compareTo(sumRes));
        assertTrue(holding.getAvailableQuantity().compareTo(BigDecimal.ZERO) >= 0);
        assertTrue(holding.getReservedQuantity().compareTo(BigDecimal.ZERO) >= 0);
    }

    @Test
    @DisplayName("1. Valid BUY LIMIT order reserves notional + fee atomically and records status history")
    void validBuyLimitOrderReservesFundsAndRecordsHistory() throws Exception {
        UserSession alice = registerAndLogin("alice.buylimit@example.com", "Alice");
        walletService.deposit(alice.userId(), "USD", new BigDecimal("2000.00"), "fund-1", "Deposit");

        String body = """
                {
                    "assetSymbol": "AAPL",
                    "side": "BUY",
                    "orderType": "LIMIT",
                    "quantity": 5.0000,
                    "limitPrice": 200.00
                }
                """;

        MvcResult result = mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "buy-lim-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Idempotent-Replay", "false"))
                .andExpect(jsonPath("$.assetSymbol").value("AAPL"))
                .andExpect(jsonPath("$.side").value("BUY"))
                .andExpect(jsonPath("$.orderType").value("LIMIT"))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.filledQuantity").value(0))
                .andExpect(jsonPath("$.remainingQuantity").value(5.0))
                .andExpect(jsonPath("$.reservedQuoteAmount").value(1000.0))
                .andExpect(jsonPath("$.reservedFeeAmount").value(1.0))
                .andExpect(jsonPath("$.reservedAssetQuantity").value(0))
                .andReturn();

        UUID orderId = UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asString());

        // Wallet reserved 1001.0000, available 999.0000
        Wallet wallet = walletRepository.findByUserIdAndCurrency(alice.userId(), "USD").orElseThrow();
        assertEquals(0, new BigDecimal("999.0000").compareTo(wallet.getAvailableBalance()));
        assertEquals(0, new BigDecimal("1001.0000").compareTo(wallet.getReservedBalance()));
        assertWalletConsistent(alice.userId());

        // Status history: PENDING -> OPEN
        mockMvc.perform(get("/api/v1/orders/" + orderId + "/history")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].fromStatus").doesNotExist())
                .andExpect(jsonPath("$[0].toStatus").value("PENDING"))
                .andExpect(jsonPath("$[1].fromStatus").value("PENDING"))
                .andExpect(jsonPath("$[1].toStatus").value("OPEN"));
    }

    @Test
    @DisplayName("2. Valid SELL LIMIT and SELL MARKET orders reserve base asset quantities atomically")
    void validSellLimitAndSellMarketOrdersReserveHoldings() throws Exception {
        UserSession alice = registerAndLogin("alice.sell@example.com", "Alice Sell");
        UserSession admin = createAdmin("admin.sell@example.com");
        assetHoldingService.adminCreditHolding(admin.userId(), alice.userId(), "BTC", new BigDecimal("2.50000000"), "Seed BTC", "seed-btc-1");

        MvcResult sellLimitRes = mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "sell-lim-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "assetSymbol": "BTC",
                                    "side": "SELL",
                                    "orderType": "LIMIT",
                                    "quantity": 1.25000000,
                                    "limitPrice": 68000.00
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.reservedAssetQuantity").value(1.25))
                .andExpect(jsonPath("$.reservedQuoteAmount").value(0))
                .andReturn();

        assertNotNull(sellLimitRes);

        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "sell-mkt-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "assetSymbol": "BTC",
                                    "side": "SELL",
                                    "orderType": "MARKET",
                                    "quantity": 0.50000000
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderType").value("MARKET"))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.reservedAssetQuantity").value(0));

        Asset btc = assetRepository.findBySymbolIgnoreCase("BTC").orElseThrow();
        AssetHolding holding = assetHoldingRepository.findByUserIdAndAssetId(alice.userId(), btc.getId()).orElseThrow();
        // SELL LIMIT rests 1.25 reserved; SELL MARKET reserved 0.50 then released 0.50 via IOC cancel
        assertEquals(0, new BigDecimal("1.25000000").compareTo(holding.getAvailableQuantity()));
        assertEquals(0, new BigDecimal("1.25000000").compareTo(holding.getReservedQuantity()));
        List<AssetHoldingTransaction> txs = assetHoldingTransactionRepository
                .findByHoldingIdOrderByCreatedAtDescIdDesc(holding.getId(), PageRequest.of(0, 20))
                .getContent();
        assertTrue(txs.stream().anyMatch(tx ->
                tx.getTransactionType() == AssetHoldingTransactionType.RESERVE
                        && tx.getQuantity().compareTo(new BigDecimal("0.50000000")) == 0));
        assertHoldingConsistent(alice.userId(), "BTC");
    }

    @Test
    @DisplayName("3. Valid BUY MARKET order enforces maxQuoteAmount inclusive price protection without exceeding cap")
    void validBuyMarketOrderWithPriceProtection() throws Exception {
        UserSession alice = registerAndLogin("alice.buymkt@example.com", "Alice Market");
        walletService.deposit(alice.userId(), "USD", new BigDecimal("1000.00"), "fund-mkt", "Deposit");

        MvcResult result = mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "buy-mkt-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "assetSymbol": "ETH",
                                    "side": "BUY",
                                    "orderType": "MARKET",
                                    "quantity": 0.25000000,
                                    "maxQuoteAmount": 500.0000
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.maxQuoteAmount").value(500.0))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.reservedQuoteAmount").value(0))
                .andExpect(jsonPath("$.reservedFeeAmount").value(0))
                .andReturn();

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        assertNotNull(json.get("id").asString());

        Wallet wallet = walletRepository.findByUserIdAndCurrency(alice.userId(), "USD").orElseThrow();
        // Reserve 500.0000 recorded during Tx 1, then released cleanly back to available via IOC when ETH book is empty
        assertEquals(0, new BigDecimal("1000.0000").compareTo(wallet.getAvailableBalance()));
        assertEquals(0, new BigDecimal("0.0000").compareTo(wallet.getReservedBalance()));
        List<WalletTransaction> txs = walletTransactionRepository
                .findByWalletIdOrderByCreatedAtDescIdDesc(wallet.getId(), PageRequest.of(0, 20))
                .getContent();
        assertTrue(txs.stream().anyMatch(tx ->
                tx.getTransactionType() == WalletTransactionType.RESERVE
                        && tx.getAmount().compareTo(new BigDecimal("500.0000")) == 0));
        assertWalletConsistent(alice.userId());

        // BUY MARKET without maxQuoteAmount is rejected
        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "buy-mkt-nocap")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "assetSymbol": "ETH",
                                    "side": "BUY",
                                    "orderType": "MARKET",
                                    "quantity": 0.1
                                }
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("4-9. Insufficient balance/holdings, inactive asset, and invalid quantity/price/precision are rejected")
    void validationAndInsufficientFundsAndInactiveAssetChecks() throws Exception {
        UserSession alice = registerAndLogin("alice.validation@example.com", "Alice Val");
        UserSession admin = createAdmin("admin.validation@example.com");
        walletService.deposit(alice.userId(), "USD", new BigDecimal("100.00"), "fund-val", "Deposit");
        assetHoldingService.adminCreditHolding(admin.userId(), alice.userId(), "AAPL", new BigDecimal("1.0000"), "Seed", "seed-aapl");

        // 4. Insufficient cash balance on BUY LIMIT
        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "insuf-cash")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "assetSymbol": "AAPL",
                                    "side": "BUY",
                                    "orderType": "LIMIT",
                                    "quantity": 1.0,
                                    "limitPrice": 150.00
                                }
                                """))
                .andExpect(status().isUnprocessableContent());

        // 5. Insufficient asset holdings on SELL LIMIT
        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "insuf-asset")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "assetSymbol": "AAPL",
                                    "side": "SELL",
                                    "orderType": "LIMIT",
                                    "quantity": 2.0,
                                    "limitPrice": 150.00
                                }
                                """))
                .andExpect(status().isUnprocessableContent());

        // 5b. Missing holding row completely (ETH)
        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "no-holding")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "assetSymbol": "ETH",
                                    "side": "SELL",
                                    "orderType": "MARKET",
                                    "quantity": 0.1
                                }
                                """))
                .andExpect(status().isUnprocessableContent());

        // 6. Inactive asset rejected for BUY and SELL
        Asset spy = assetRepository.findBySymbolIgnoreCase("SPY").orElseThrow();
        spy.changeActiveStatus(false);
        assetRepository.saveAndFlush(spy);

        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "inactive-buy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "assetSymbol": "SPY",
                                    "side": "BUY",
                                    "orderType": "LIMIT",
                                    "quantity": 0.1,
                                    "limitPrice": 500.00
                                }
                                """))
                .andExpect(status().isUnprocessableContent());

        // 7. Invalid quantity precision (AAPL allows max 4 decimals)
        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "bad-qty-prec")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "assetSymbol": "AAPL",
                                    "side": "BUY",
                                    "orderType": "LIMIT",
                                    "quantity": 0.12345,
                                    "limitPrice": 50.00
                                }
                                """))
                .andExpect(status().isBadRequest());

        // 8. Invalid price precision (AAPL allows max 2 decimals)
        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "bad-price-prec")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "assetSymbol": "AAPL",
                                    "side": "BUY",
                                    "orderType": "LIMIT",
                                    "quantity": 1.0,
                                    "limitPrice": 50.123
                                }
                                """))
                .andExpect(status().isBadRequest());

        // 9. Zero and negative quantities rejected
        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "zero-qty")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "assetSymbol": "AAPL",
                                    "side": "BUY",
                                    "orderType": "LIMIT",
                                    "quantity": 0,
                                    "limitPrice": 50.00
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.quantity").exists());

        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "neg-qty")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "assetSymbol": "AAPL",
                                    "side": "BUY",
                                    "orderType": "LIMIT",
                                    "quantity": -1,
                                    "limitPrice": 50.00
                                }
                                """))
                .andExpect(status().isBadRequest());

        assertEquals(0, orderRepository.findFilteredUserOrders(alice.userId(), null, null, null, PageRequest.of(0, 20)).getTotalElements());
        assertWalletConsistent(alice.userId());
        assertHoldingConsistent(alice.userId(), "AAPL");
    }

    @Test
    @DisplayName("10-11. Idempotent replay returns original order and mismatched payload returns 409 Conflict")
    void idempotencyReplayAndConflictOnPayloadMismatch() throws Exception {
        UserSession alice = registerAndLogin("alice.idemord@example.com", "Alice Idem");
        walletService.deposit(alice.userId(), "USD", new BigDecimal("1000.00"), "fund-idem", "Deposit");

        String body = """
                {
                    "assetSymbol": "AAPL",
                    "side": "BUY",
                    "orderType": "LIMIT",
                    "quantity": 2.0000,
                    "limitPrice": 100.00
                }
                """;

        MvcResult first = mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "ord-idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Idempotent-Replay", "false"))
                .andReturn();
        String orderId = objectMapper.readTree(first.getResponse().getContentAsString()).get("id").asString();

        // Identical retry -> 200 OK, replay=true, same order ID, no double reservation
        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "ord-idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Idempotent-Replay", "true"))
                .andExpect(jsonPath("$.id").value(orderId));

        // Same key with different quantity -> 409 Conflict
        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "ord-idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "assetSymbol": "AAPL",
                                    "side": "BUY",
                                    "orderType": "LIMIT",
                                    "quantity": 3.0000,
                                    "limitPrice": 100.00
                                }
                                """))
                .andExpect(status().isConflict());

        assertEquals(1, orderRepository.findFilteredUserOrders(alice.userId(), null, null, null, PageRequest.of(0, 20)).getTotalElements());
        Wallet wallet = walletRepository.findByUserIdAndCurrency(alice.userId(), "USD").orElseThrow();
        assertEquals(0, new BigDecimal("200.2000").compareTo(wallet.getReservedBalance()));
        assertWalletConsistent(alice.userId());
    }

    @Test
    @DisplayName("12-13. Concurrent duplicate orders and concurrent competing orders stay consistent")
    void concurrentDuplicateAndCompetingOrders() throws Exception {
        // 12. Concurrent duplicate order submissions (8 threads, identical key)
        UserSession alice = registerAndLogin("alice.concdup@example.com", "Alice ConcDup");
        walletService.deposit(alice.userId(), "USD", new BigDecimal("1000.00"), "fund-cd", "Deposit");

        int dupThreads = 8;
        ExecutorService exec1 = Executors.newFixedThreadPool(dupThreads);
        CountDownLatch ready1 = new CountDownLatch(dupThreads);
        CountDownLatch start1 = new CountDownLatch(1);
        AtomicInteger freshCount = new AtomicInteger();
        AtomicInteger replayCount = new AtomicInteger();
        List<Future<?>> futures1 = new ArrayList<>();

        var req = new com.securetrade.order.api.dto.PlaceOrderRequest(
                "AAPL", com.securetrade.order.domain.OrderSide.BUY, com.securetrade.order.domain.OrderType.LIMIT,
                new BigDecimal("2"), new BigDecimal("100.00"), null
        );

        for (int i = 0; i < dupThreads; i++) {
            futures1.add(exec1.submit(() -> {
                ready1.countDown();
                try {
                    start1.await(5, TimeUnit.SECONDS);
                    var res = orderService.placeOrder(alice.userId(), req, "shared-order-key");
                    if (res.idempotentReplay()) {
                        replayCount.incrementAndGet();
                    } else {
                        freshCount.incrementAndGet();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    fail(e);
                }
            }));
        }

        assertTrue(ready1.await(10, TimeUnit.SECONDS));
        start1.countDown();
        for (Future<?> f : futures1) {
            f.get(15, TimeUnit.SECONDS);
        }
        exec1.shutdown();

        assertEquals(1, freshCount.get());
        assertEquals(dupThreads - 1, replayCount.get());
        assertEquals(1, orderRepository.findFilteredUserOrders(alice.userId(), null, null, null, PageRequest.of(0, 20)).getTotalElements());
        assertWalletConsistent(alice.userId());

        // 13. Concurrent competing orders against the same wallet (10 threads, each needing 300.3000 with 1000.0000 balance)
        UserSession bob = registerAndLogin("bob.conccomp@example.com", "Bob ConcComp");
        walletService.deposit(bob.userId(), "USD", new BigDecimal("1000.00"), "fund-cc", "Deposit");

        int compThreads = 10;
        ExecutorService exec2 = Executors.newFixedThreadPool(compThreads);
        CountDownLatch ready2 = new CountDownLatch(compThreads);
        CountDownLatch start2 = new CountDownLatch(1);
        AtomicInteger orderSuccesses = new AtomicInteger();
        AtomicInteger orderRejections = new AtomicInteger();
        List<Future<?>> futures2 = new ArrayList<>();

        var compReq = new com.securetrade.order.api.dto.PlaceOrderRequest(
                "AAPL", com.securetrade.order.domain.OrderSide.BUY, com.securetrade.order.domain.OrderType.LIMIT,
                new BigDecimal("3"), new BigDecimal("100.00"), null
        ); // 300.00 + 0.30 fee = 300.3000 per order -> max 3 orders out of 1000.00

        for (int i = 0; i < compThreads; i++) {
            final String key = "comp-ord-" + i;
            futures2.add(exec2.submit(() -> {
                ready2.countDown();
                try {
                    start2.await(5, TimeUnit.SECONDS);
                    orderService.placeOrder(bob.userId(), compReq, key);
                    orderSuccesses.incrementAndGet();
                } catch (com.securetrade.common.exception.InsufficientFundsException ex) {
                    orderRejections.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    fail(e);
                }
            }));
        }

        assertTrue(ready2.await(10, TimeUnit.SECONDS));
        start2.countDown();
        for (Future<?> f : futures2) {
            f.get(15, TimeUnit.SECONDS);
        }
        exec2.shutdown();

        assertEquals(3, orderSuccesses.get());
        assertEquals(7, orderRejections.get());
        Wallet bobWallet = walletRepository.findByUserIdAndCurrency(bob.userId(), "USD").orElseThrow();
        assertEquals(0, new BigDecimal("99.1000").compareTo(bobWallet.getAvailableBalance()));
        assertEquals(0, new BigDecimal("900.9000").compareTo(bobWallet.getReservedBalance()));
        assertWalletConsistent(bob.userId());
    }

    @Test
    @DisplayName("14-16. Order cancellation releases exact reservation once and rejects repeated cancellation")
    void orderCancellationReleasesReservationOnceAndPreventsDoubleRelease() throws Exception {
        UserSession alice = registerAndLogin("alice.cancel@example.com", "Alice Cancel");
        UserSession admin = createAdmin("admin.cancel@example.com");
        walletService.deposit(alice.userId(), "USD", new BigDecimal("1000.00"), "fund-can", "Deposit");
        assetHoldingService.adminCreditHolding(admin.userId(), alice.userId(), "ETH", new BigDecimal("4.0"), "Seed ETH", "seed-eth");

        // BUY LIMIT cancel
        MvcResult buyRes = mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "can-buy-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "assetSymbol": "AAPL",
                                    "side": "BUY",
                                    "orderType": "LIMIT",
                                    "quantity": 4.0,
                                    "limitPrice": 100.00
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID buyOrderId = UUID.fromString(objectMapper.readTree(buyRes.getResponse().getContentAsString()).get("id").asString());

        mockMvc.perform(post("/api/v1/orders/" + buyOrderId + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"Price moved\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.reservedQuoteAmount").value(0))
                .andExpect(jsonPath("$.reservedFeeAmount").value(0))
                .andExpect(jsonPath("$.cancellationReason").value("Price moved"));

        // Repeated cancel -> 409 Conflict, no double release
        mockMvc.perform(post("/api/v1/orders/" + buyOrderId + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token()))
                .andExpect(status().isConflict());

        Wallet wallet = walletRepository.findByUserIdAndCurrency(alice.userId(), "USD").orElseThrow();
        assertEquals(0, new BigDecimal("1000.0000").compareTo(wallet.getAvailableBalance()));
        assertEquals(0, new BigDecimal("0.0000").compareTo(wallet.getReservedBalance()));
        assertWalletConsistent(alice.userId());

        // SELL LIMIT cancel
        MvcResult sellRes = mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "can-sell-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "assetSymbol": "ETH",
                                    "side": "SELL",
                                    "orderType": "LIMIT",
                                    "quantity": 2.5,
                                    "limitPrice": 3500.00
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID sellOrderId = UUID.fromString(objectMapper.readTree(sellRes.getResponse().getContentAsString()).get("id").asString());

        mockMvc.perform(post("/api/v1/orders/" + sellOrderId + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.reservedAssetQuantity").value(0));

        mockMvc.perform(post("/api/v1/orders/" + sellOrderId + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token()))
                .andExpect(status().isConflict());

        Asset eth = assetRepository.findBySymbolIgnoreCase("ETH").orElseThrow();
        AssetHolding holding = assetHoldingRepository.findByUserIdAndAssetId(alice.userId(), eth.getId()).orElseThrow();
        assertEquals(0, new BigDecimal("4.00000000").compareTo(holding.getAvailableQuantity()));
        assertEquals(0, new BigDecimal("0.00000000").compareTo(holding.getReservedQuantity()));
        assertHoldingConsistent(alice.userId(), "ETH");

        // Status history has PENDING -> OPEN -> CANCELLED
        mockMvc.perform(get("/api/v1/orders/" + buyOrderId + "/history")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[2].fromStatus").value("OPEN"))
                .andExpect(jsonPath("$[2].toStatus").value("CANCELLED"));
    }

    @Test
    @DisplayName("17-18. BOLA/IDOR isolation (including ADMIN), unauthenticated rejection, and mass assignment prevention")
    void authorizationAndMassAssignmentProtection() throws Exception {
        UserSession alice = registerAndLogin("alice.authz@example.com", "Alice Authz");
        UserSession bob = registerAndLogin("bob.authz@example.com", "Bob Authz");
        UserSession admin = createAdmin("admin.authz@example.com");

        walletService.deposit(alice.userId(), "USD", new BigDecimal("1000.00"), "fund-a", "Deposit");
        walletService.deposit(bob.userId(), "USD", new BigDecimal("1000.00"), "fund-b", "Deposit");

        // Alice places an order with forged mass-assignment fields
        String forgedOrder = """
                {
                    "userId": "%s",
                    "status": "FILLED",
                    "filledQuantity": 5.0,
                    "reservedQuoteAmount": 0.0,
                    "assetSymbol": "AAPL",
                    "side": "BUY",
                    "orderType": "LIMIT",
                    "quantity": 2.0,
                    "limitPrice": 100.00
                }
                """.formatted(bob.userId());

        MvcResult created = mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "mass-assign-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(forgedOrder))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.filledQuantity").value(0))
                .andExpect(jsonPath("$.reservedQuoteAmount").value(200.0))
                .andExpect(jsonPath("$.reservedFeeAmount").value(0.2))
                .andReturn();

        UUID aliceOrderId = UUID.fromString(objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asString());

        // Order belongs strictly to Alice, not Bob
        Order persisted = orderRepository.findById(aliceOrderId).orElseThrow();
        assertEquals(alice.userId(), persisted.getUser().getId());

        // Unauthenticated requests rejected with 401
        mockMvc.perform(get("/api/v1/orders")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/orders/" + aliceOrderId)).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/orders/" + aliceOrderId + "/cancel")).andExpect(status().isUnauthorized());

        // Bob cannot list, view, inspect history, or cancel Alice's order
        mockMvc.perform(get("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bob.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));

        mockMvc.perform(get("/api/v1/orders/" + aliceOrderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bob.token()))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/orders/" + aliceOrderId + "/history")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bob.token()))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/orders/" + aliceOrderId + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bob.token()))
                .andExpect(status().isNotFound());

        // Even ADMIN cannot view or cancel another user's order via user order endpoints
        mockMvc.perform(get("/api/v1/orders/" + aliceOrderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.token()))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/orders/" + aliceOrderId + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.token()))
                .andExpect(status().isNotFound());

        assertEquals(OrderStatus.OPEN, orderRepository.findById(aliceOrderId).orElseThrow().getStatus());
    }
}
