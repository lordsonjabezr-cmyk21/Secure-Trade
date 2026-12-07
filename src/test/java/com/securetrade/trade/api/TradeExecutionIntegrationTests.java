package com.securetrade.trade.api;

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
import com.securetrade.security.JwtService;
import com.securetrade.support.AbstractPostgresIntegrationTest;
import com.securetrade.trade.domain.AccountingAccountType;
import com.securetrade.trade.domain.AccountingCategory;
import com.securetrade.trade.domain.AccountingEntrySide;
import com.securetrade.trade.domain.AccountingJournalEntry;
import com.securetrade.trade.domain.Trade;
import com.securetrade.trade.domain.TradeExecution;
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
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "securetrade.trading.scheduling-enabled=false")
@AutoConfigureMockMvc
class TradeExecutionIntegrationTests extends AbstractPostgresIntegrationTest {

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
    private OrderRepository orderRepository;

    @Autowired
    private OrderStatusHistoryRepository orderStatusHistoryRepository;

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

    private String placeOrder(UserSession user, String idempotencyKey, String jsonBody) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.token())
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonBody))
                .andExpect(status().isCreated())
                .andReturn();
        return res.getResponse().getContentAsString();
    }

    private void assertGlobalReconciliation() {
        List<Trade> allTrades = tradeRepository.findAll();
        List<AccountingJournalEntry> allJournal = journalEntryRepository.findAll();

        // 1. Per-trade balanced journal and execution invariants
        for (Trade trade : allTrades) {
            assertNotEquals(trade.getBuyerUser().getId(), trade.getSellerUser().getId());

            List<TradeExecution> execs = tradeExecutionRepository.findAll().stream()
                    .filter(e -> e.getTrade().getId().equals(trade.getId()))
                    .toList();
            assertEquals(2, execs.size());

            List<AccountingJournalEntry> entries = allJournal.stream()
                    .filter(j -> j.getTrade().getId().equals(trade.getId()))
                    .toList();
            assertFalse(entries.isEmpty());

            Map<String, BigDecimal> perInstrument = new HashMap<>();
            Map<AccountingCategory, BigDecimal> perCategory = new EnumMap<>(AccountingCategory.class);
            for (AccountingJournalEntry j : entries) {
                BigDecimal signed = j.getEntrySide() == AccountingEntrySide.DEBIT ? j.getAmount() : j.getAmount().negate();
                perInstrument.merge(j.getInstrumentCode(), signed, BigDecimal::add);
                perCategory.merge(j.getCategory(), signed, BigDecimal::add);
            }
            perInstrument.values().forEach(v -> assertEquals(0, BigDecimal.ZERO.compareTo(v)));
            perCategory.values().forEach(v -> assertEquals(0, BigDecimal.ZERO.compareTo(v)));
        }

        // 2. Principal, fees, and asset sums across all trades reconcile with accounting journal
        BigDecimal tradePrincipalSum = allTrades.stream().map(Trade::getQuoteAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal tradeBuyerFeeSum = allTrades.stream().map(Trade::getBuyerFeeAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal tradeSellerFeeSum = allTrades.stream().map(Trade::getSellerFeeAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal tradeQtySum = allTrades.stream().map(Trade::getExecutedQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal journalPrincipalDebit = allJournal.stream()
                .filter(j -> j.getCategory() == AccountingCategory.PRINCIPAL_SETTLEMENT && j.getEntrySide() == AccountingEntrySide.DEBIT)
                .map(AccountingJournalEntry::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal journalPrincipalCredit = allJournal.stream()
                .filter(j -> j.getCategory() == AccountingCategory.PRINCIPAL_SETTLEMENT && j.getEntrySide() == AccountingEntrySide.CREDIT)
                .map(AccountingJournalEntry::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, tradePrincipalSum.compareTo(journalPrincipalDebit));
        assertEquals(0, tradePrincipalSum.compareTo(journalPrincipalCredit));

        BigDecimal platformBuyerFee = allJournal.stream()
                .filter(j -> j.getCategory() == AccountingCategory.BUYER_FEE
                        && j.getAccountType() == AccountingAccountType.PLATFORM_FEE_REVENUE
                        && j.getEntrySide() == AccountingEntrySide.CREDIT)
                .map(AccountingJournalEntry::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal platformSellerFee = allJournal.stream()
                .filter(j -> j.getCategory() == AccountingCategory.SELLER_FEE
                        && j.getAccountType() == AccountingAccountType.PLATFORM_FEE_REVENUE
                        && j.getEntrySide() == AccountingEntrySide.CREDIT)
                .map(AccountingJournalEntry::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, tradeBuyerFeeSum.compareTo(platformBuyerFee));
        assertEquals(0, tradeSellerFeeSum.compareTo(platformSellerFee));

        BigDecimal assetDebit = allJournal.stream()
                .filter(j -> j.getCategory() == AccountingCategory.ASSET_DELIVERY && j.getEntrySide() == AccountingEntrySide.DEBIT)
                .map(AccountingJournalEntry::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, tradeQtySum.compareTo(assetDebit));

        // 3. Global USD cash conservation + per-wallet ledger consistency
        List<Wallet> wallets = walletRepository.findAll();
        BigDecimal externalNetCashIn = BigDecimal.ZERO;
        BigDecimal totalWalletBalances = BigDecimal.ZERO;
        for (Wallet w : wallets) {
            List<WalletTransaction> txs = walletTransactionRepository
                    .findByWalletIdOrderByCreatedAtDescIdDesc(w.getId(), PageRequest.of(0, 5000))
                    .getContent();
            BigDecimal sumAvail = txs.stream().map(WalletTransaction::getAvailableDelta).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal sumRes = txs.stream().map(WalletTransaction::getReservedDelta).reduce(BigDecimal.ZERO, BigDecimal::add);
            assertEquals(0, w.getAvailableBalance().compareTo(sumAvail));
            assertEquals(0, w.getReservedBalance().compareTo(sumRes));
            assertTrue(w.getAvailableBalance().compareTo(BigDecimal.ZERO) >= 0);
            assertTrue(w.getReservedBalance().compareTo(BigDecimal.ZERO) >= 0);

            totalWalletBalances = totalWalletBalances.add(w.getAvailableBalance()).add(w.getReservedBalance());
            for (WalletTransaction tx : txs) {
                if (tx.getTransactionType() == WalletTransactionType.DEPOSIT) {
                    externalNetCashIn = externalNetCashIn.add(tx.getAmount());
                } else if (tx.getTransactionType() == WalletTransactionType.WITHDRAWAL) {
                    externalNetCashIn = externalNetCashIn.subtract(tx.getAmount());
                }
            }
        }
        assertEquals(0, externalNetCashIn.compareTo(totalWalletBalances.add(platformBuyerFee).add(platformSellerFee)));

        // 4. Global asset conservation + per-holding ledger consistency
        List<AssetHolding> holdings = assetHoldingRepository.findAll();
        BigDecimal externalNetAssetIn = BigDecimal.ZERO;
        BigDecimal totalHoldingQty = BigDecimal.ZERO;
        for (AssetHolding h : holdings) {
            List<AssetHoldingTransaction> txs = assetHoldingTransactionRepository
                    .findByHoldingIdOrderByCreatedAtDescIdDesc(h.getId(), PageRequest.of(0, 5000))
                    .getContent();
            BigDecimal sumAvail = txs.stream().map(AssetHoldingTransaction::getAvailableDelta).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal sumRes = txs.stream().map(AssetHoldingTransaction::getReservedDelta).reduce(BigDecimal.ZERO, BigDecimal::add);
            assertEquals(0, h.getAvailableQuantity().compareTo(sumAvail));
            assertEquals(0, h.getReservedQuantity().compareTo(sumRes));
            assertTrue(h.getAvailableQuantity().compareTo(BigDecimal.ZERO) >= 0);
            assertTrue(h.getReservedQuantity().compareTo(BigDecimal.ZERO) >= 0);

            totalHoldingQty = totalHoldingQty.add(h.getAvailableQuantity()).add(h.getReservedQuantity());
            for (AssetHoldingTransaction tx : txs) {
                if (tx.getTransactionType() == AssetHoldingTransactionType.CREDIT) {
                    externalNetAssetIn = externalNetAssetIn.add(tx.getQuantity());
                } else if (tx.getTransactionType() == AssetHoldingTransactionType.DEBIT) {
                    externalNetAssetIn = externalNetAssetIn.subtract(tx.getQuantity());
                }
            }
        }
        assertEquals(0, externalNetAssetIn.compareTo(totalHoldingQty));
    }

    @Test
    @DisplayName("Full LIMIT match executes at resting maker price, releases excess reserve, reconciles, and enforces BOLA")
    void fullLimitMatchMakerPriceReconcilesAndEnforcesBola() throws Exception {
        UserSession admin = createAdmin("admin.t1@example.com");
        UserSession seller = registerAndLogin("seller.t1@example.com", "Seller One");
        UserSession buyer = registerAndLogin("buyer.t1@example.com", "Buyer One");
        UserSession outsider = registerAndLogin("outsider.t1@example.com", "Outsider");

        assetHoldingService.adminCreditHolding(admin.userId(), seller.userId(), "AAPL", new BigDecimal("10.0000"), "Seed", "seed-s1");
        walletService.deposit(buyer.userId(), "USD", new BigDecimal("2000.00"), "dep-b1", "Deposit");

        // Maker sells 10 AAPL @ 100.00
        String sellJson = placeOrder(seller, "sell-1", """
                {"assetSymbol":"AAPL","side":"SELL","orderType":"LIMIT","quantity":10,"limitPrice":100.00}
                """);
        UUID sellOrderId = UUID.fromString(objectMapper.readTree(sellJson).get("id").asString());

        // Taker buys 10 AAPL @ limit 110.00 -> must execute at maker price 100.00 (1000.00 principal + 1.00 fee = 1001.00)
        // Buyer reserved 1100.00 + 1.10 = 1101.10, so 100.10 excess must be released!
        String buyJson = placeOrder(buyer, "buy-1", """
                {"assetSymbol":"AAPL","side":"BUY","orderType":"LIMIT","quantity":10,"limitPrice":110.00}
                """);
        JsonNode buyNode = objectMapper.readTree(buyJson);
        UUID buyOrderId = UUID.fromString(buyNode.get("id").asString());

        assertEquals("FILLED", buyNode.get("status").asString());
        assertEquals(0, new BigDecimal("1000.0000").compareTo(new BigDecimal(buyNode.get("cumulativeQuoteAmount").asString())));
        assertEquals(0, new BigDecimal("1.0000").compareTo(new BigDecimal(buyNode.get("cumulativeFeeAmount").asString())));
        assertEquals(0, BigDecimal.ZERO.compareTo(new BigDecimal(buyNode.get("reservedQuoteAmount").asString())));

        Wallet buyerWallet = walletRepository.findByUserIdAndCurrency(buyer.userId(), "USD").orElseThrow();
        Wallet sellerWallet = walletRepository.findByUserIdAndCurrency(seller.userId(), "USD").orElseThrow();
        assertEquals(0, new BigDecimal("999.0000").compareTo(buyerWallet.getAvailableBalance()));
        assertEquals(0, BigDecimal.ZERO.compareTo(buyerWallet.getReservedBalance()));
        assertEquals(0, new BigDecimal("999.0000").compareTo(sellerWallet.getAvailableBalance())); // 1000 - 1.00 fee

        Asset aapl = assetRepository.findBySymbolIgnoreCase("AAPL").orElseThrow();
        AssetHolding buyerHolding = assetHoldingRepository.findByUserIdAndAssetId(buyer.userId(), aapl.getId()).orElseThrow();
        AssetHolding sellerHolding = assetHoldingRepository.findByUserIdAndAssetId(seller.userId(), aapl.getId()).orElseThrow();
        assertEquals(0, new BigDecimal("10.00000000").compareTo(buyerHolding.getAvailableQuantity()));
        assertEquals(0, BigDecimal.ZERO.compareTo(sellerHolding.getAvailableQuantity()));
        assertEquals(0, BigDecimal.ZERO.compareTo(sellerHolding.getReservedQuantity()));

        assertGlobalReconciliation();

        // API assertions & BOLA/IDOR protection
        mockMvc.perform(get("/api/v1/orders/" + buyOrderId + "/executions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + buyer.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].side").value("BUY"))
                .andExpect(jsonPath("$[0].executionPrice").value(100.0))
                .andExpect(jsonPath("$[0].executedQuantity").value(10.0));

        MvcResult buyerTrades = mockMvc.perform(get("/api/v1/trades?assetSymbol=AAPL")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + buyer.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].side").value("BUY"))
                .andExpect(jsonPath("$.items[0].orderId").value(buyOrderId.toString()))
                .andReturn();
        String tradeId = objectMapper.readTree(buyerTrades.getResponse().getContentAsString())
                .get("items").get(0).get("tradeId").asString();
        String rawTradeJson = buyerTrades.getResponse().getContentAsString();
        assertFalse(rawTradeJson.contains(seller.userId().toString()));
        assertFalse(rawTradeJson.contains(sellOrderId.toString()));

        mockMvc.perform(get("/api/v1/trades/" + tradeId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + seller.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.side").value("SELL"))
                .andExpect(jsonPath("$.orderId").value(sellOrderId.toString()));

        // Outsider IDOR attempts blocked with 404
        mockMvc.perform(get("/api/v1/trades/" + tradeId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsider.token()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/orders/" + buyOrderId + "/executions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsider.token()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/trades"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Multi-order sweep honors strict price-time priority and partial fill preserves remainder reservation")
    void multiOrderPriceTimePriorityAndPartialFillCancel() throws Exception {
        UserSession admin = createAdmin("admin.pt@example.com");
        UserSession seller1 = registerAndLogin("s1.pt@example.com", "Seller 1");
        UserSession seller2 = registerAndLogin("s2.pt@example.com", "Seller 2");
        UserSession seller3 = registerAndLogin("s3.pt@example.com", "Seller 3");
        UserSession buyer = registerAndLogin("b.pt@example.com", "Buyer");

        assetHoldingService.adminCreditHolding(admin.userId(), seller1.userId(), "AAPL", new BigDecimal("5"), "Seed", "pt-1");
        assetHoldingService.adminCreditHolding(admin.userId(), seller2.userId(), "AAPL", new BigDecimal("5"), "Seed", "pt-2");
        assetHoldingService.adminCreditHolding(admin.userId(), seller3.userId(), "AAPL", new BigDecimal("5"), "Seed", "pt-3");
        walletService.deposit(buyer.userId(), "USD", new BigDecimal("5000.00"), "pt-dep", "Deposit");

        // Rest sells: S1 @ 100 (earlier), S2 @ 95 (best price), S3 @ 100 (later), plus non-crossing S4 @ 120
        String s1Id = objectMapper.readTree(placeOrder(seller1, "s1",
                "{\"assetSymbol\":\"AAPL\",\"side\":\"SELL\",\"orderType\":\"LIMIT\",\"quantity\":2,\"limitPrice\":100.00}"))
                .get("id").asString();
        Thread.sleep(5);
        String s2Id = objectMapper.readTree(placeOrder(seller2, "s2",
                "{\"assetSymbol\":\"AAPL\",\"side\":\"SELL\",\"orderType\":\"LIMIT\",\"quantity\":3,\"limitPrice\":95.00}"))
                .get("id").asString();
        Thread.sleep(5);
        String s3Id = objectMapper.readTree(placeOrder(seller3, "s3",
                "{\"assetSymbol\":\"AAPL\",\"side\":\"SELL\",\"orderType\":\"LIMIT\",\"quantity\":4,\"limitPrice\":100.00}"))
                .get("id").asString();
        String s4Id = objectMapper.readTree(placeOrder(seller1, "s4",
                "{\"assetSymbol\":\"AAPL\",\"side\":\"SELL\",\"orderType\":\"LIMIT\",\"quantity\":2,\"limitPrice\":120.00}"))
                .get("id").asString();

        // Buyer bids for 7 AAPL @ 105.00: must match S2 (3 @ 95), S1 (2 @ 100), then partially fill S3 (2 of 4 @ 100)
        placeOrder(buyer, "b-sweep",
                "{\"assetSymbol\":\"AAPL\",\"side\":\"BUY\",\"orderType\":\"LIMIT\",\"quantity\":7,\"limitPrice\":105.00}");

        Order s2Order = orderRepository.findById(UUID.fromString(s2Id)).orElseThrow();
        Order s1Order = orderRepository.findById(UUID.fromString(s1Id)).orElseThrow();
        Order s3Order = orderRepository.findById(UUID.fromString(s3Id)).orElseThrow();
        Order s4Order = orderRepository.findById(UUID.fromString(s4Id)).orElseThrow();

        assertEquals(OrderStatus.FILLED, s2Order.getStatus());
        assertEquals(OrderStatus.FILLED, s1Order.getStatus());
        assertEquals(OrderStatus.PARTIALLY_FILLED, s3Order.getStatus());
        assertEquals(0, new BigDecimal("2.00000000").compareTo(s3Order.getFilledQuantity()));
        assertEquals(0, new BigDecimal("2.00000000").compareTo(s3Order.getReservedAssetQuantity()));
        assertEquals(OrderStatus.OPEN, s4Order.getStatus());

        // Seller 3 cancels remaining 2 AAPL on partially filled order -> reserved released cleanly
        mockMvc.perform(post("/api/v1/orders/" + s3Id + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + seller3.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Cancel remainder\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.reservedAssetQuantity").value(0));

        assertGlobalReconciliation();
    }

    @Test
    @DisplayName("BUY MARKET enforces inclusive maxQuoteAmount cap, cancels remainder IOC, and prevents self-trading")
    void buyMarketCapIocAndSelfTradePrevention() throws Exception {
        UserSession admin = createAdmin("admin.mkt@example.com");
        UserSession seller = registerAndLogin("seller.mkt@example.com", "Seller Market");
        UserSession buyer = registerAndLogin("buyer.mkt@example.com", "Buyer Market");

        assetHoldingService.adminCreditHolding(admin.userId(), seller.userId(), "AAPL", new BigDecimal("10"), "Seed", "mk-s1");
        assetHoldingService.adminCreditHolding(admin.userId(), buyer.userId(), "AAPL", new BigDecimal("5"), "Seed self", "mk-b-asset");
        walletService.deposit(buyer.userId(), "USD", new BigDecimal("1000.00"), "mk-dep", "Deposit");

        // Buyer puts his own SELL LIMIT @ 40 -> must NEVER match buyer's own BUY MARKET (self-trade prevention)
        placeOrder(buyer, "self-sell",
                "{\"assetSymbol\":\"AAPL\",\"side\":\"SELL\",\"orderType\":\"LIMIT\",\"quantity\":5,\"limitPrice\":40.00}");

        // External seller puts SELL LIMIT 10 @ 50.00
        placeOrder(seller, "ext-sell",
                "{\"assetSymbol\":\"AAPL\",\"side\":\"SELL\",\"orderType\":\"LIMIT\",\"quantity\":10,\"limitPrice\":50.00}");

        // Buyer submits BUY MARKET quantity 10 with maxQuoteAmount = 200.20 (can only afford 4 @ 50 = 200 + 0.20 fee = 200.20)
        JsonNode buyMkt = objectMapper.readTree(placeOrder(buyer, "buy-mkt-cap",
                "{\"assetSymbol\":\"AAPL\",\"side\":\"BUY\",\"orderType\":\"MARKET\",\"quantity\":10,\"maxQuoteAmount\":200.20}"));

        assertEquals("CANCELLED", buyMkt.get("status").asString()); // MARKET IOC never rests!
        assertEquals(0, new BigDecimal("4.0000").compareTo(new BigDecimal(buyMkt.get("filledQuantity").asString())));
        assertEquals(0, new BigDecimal("200.0000").compareTo(new BigDecimal(buyMkt.get("cumulativeQuoteAmount").asString())));
        assertEquals(0, new BigDecimal("0.2000").compareTo(new BigDecimal(buyMkt.get("cumulativeFeeAmount").asString())));
        assertEquals(0, BigDecimal.ZERO.compareTo(new BigDecimal(buyMkt.get("reservedQuoteAmount").asString())));
        assertEquals(0, BigDecimal.ZERO.compareTo(new BigDecimal(buyMkt.get("reservedFeeAmount").asString())));

        assertGlobalReconciliation();
    }

    @Test
    @DisplayName("Micro-fill sequence maintains bounded cumulative fee rounding without exceeding reservation")
    void microFillCumulativeFeeConsistency() throws Exception {
        UserSession admin = createAdmin("admin.micro@example.com");
        UserSession seller = registerAndLogin("seller.micro@example.com", "Seller Micro");
        UserSession buyer = registerAndLogin("buyer.micro@example.com", "Buyer Micro");

        assetHoldingService.adminCreditHolding(admin.userId(), seller.userId(), "AAPL", new BigDecimal("20"), "Seed", "mc-s1");
        walletService.deposit(buyer.userId(), "USD", new BigDecimal("100.00"), "mc-b1", "Deposit");

        // Buyer places 1 BUY LIMIT of 10 shares @ 1.00 = 10.00 principal, 0.01 fee reserved
        String buyJson = placeOrder(buyer, "micro-buy",
                "{\"assetSymbol\":\"AAPL\",\"side\":\"BUY\",\"orderType\":\"LIMIT\",\"quantity\":10,\"limitPrice\":1.00}");
        String buyOrderId = objectMapper.readTree(buyJson).get("id").asString();

        // Execute 10 tiny SELL MARKET fills of 1 share each (10 * $1.00 fills against buyer maker!)
        for (int i = 1; i <= 10; i++) {
            placeOrder(seller, "micro-sell-" + i,
                    "{\"assetSymbol\":\"AAPL\",\"side\":\"SELL\",\"orderType\":\"MARKET\",\"quantity\":1}");
        }

        Order completedBuy = orderRepository.findById(UUID.fromString(buyOrderId)).orElseThrow();
        assertEquals(OrderStatus.FILLED, completedBuy.getStatus());
        assertEquals(0, new BigDecimal("10.0000").compareTo(completedBuy.getCumulativeQuoteAmount()));
        // Total cumulative fee across 10 x $1 micro-fills must equal exact 0.0100 (NOT 10 * 0.01 = 0.10!)
        assertEquals(0, new BigDecimal("0.0100").compareTo(completedBuy.getCumulativeFeeAmount()));
        assertGlobalReconciliation();
    }
}
