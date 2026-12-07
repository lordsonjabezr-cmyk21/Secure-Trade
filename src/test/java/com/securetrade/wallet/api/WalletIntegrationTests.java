package com.securetrade.wallet.api;

import com.securetrade.common.exception.InsufficientFundsException;
import com.securetrade.identity.api.LoginRequest;
import com.securetrade.identity.api.RegisterRequest;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.repository.UserRepository;
import com.securetrade.support.AbstractPostgresIntegrationTest;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class WalletIntegrationTests extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private WalletService walletService;

    @Autowired
    private WalletRepository walletRepository;

    @Autowired
    private WalletTransactionRepository walletTransactionRepository;

    @Autowired
    private UserRepository userRepository;

    @BeforeEach
    @AfterEach
    void cleanDatabase() {
        walletTransactionRepository.deleteAllInBatch();
        walletRepository.deleteAllInBatch();
        userRepository.deleteAllInBatch();
    }

    private record RegisteredUserSession(UUID userId, String email, String accessToken) {
    }

    private RegisteredUserSession registerAndLogin(String email, String fullName) throws Exception {
        RegisterRequest registerRequest = new RegisterRequest(
                email,
                "SecureTrade@123",
                fullName
        );

        MvcResult regResult = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registerRequest)))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode regJson = objectMapper.readTree(regResult.getResponse().getContentAsString());
        UUID userId = UUID.fromString(regJson.get("id").asString());

        LoginRequest loginRequest = new LoginRequest(email, "SecureTrade@123");
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(loginRequest)))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginJson = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String token = loginJson.get("accessToken").asString();
        return new RegisteredUserSession(userId, email, token);
    }

    private void assertLedgerConsistent(UUID userId, String currency) {
        Wallet wallet = walletRepository.findByUserIdAndCurrency(userId, currency).orElseThrow();
        List<WalletTransaction> allTxs = walletTransactionRepository
                .findByWalletIdOrderByCreatedAtDescIdDesc(wallet.getId(), PageRequest.of(0, 1000))
                .getContent();

        BigDecimal sumAvailable = allTxs.stream()
                .map(WalletTransaction::getAvailableDelta)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal sumReserved = allTxs.stream()
                .map(WalletTransaction::getReservedDelta)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        assertEquals(0, wallet.getAvailableBalance().compareTo(sumAvailable),
                "Wallet availableBalance must equal sum of availableDelta ledger entries");
        assertEquals(0, wallet.getReservedBalance().compareTo(sumReserved),
                "Wallet reservedBalance must equal sum of reservedDelta ledger entries");
        assertTrue(wallet.getAvailableBalance().compareTo(BigDecimal.ZERO) >= 0);
        assertTrue(wallet.getReservedBalance().compareTo(BigDecimal.ZERO) >= 0);
    }

    @Test
    @DisplayName("1. Registration automatically provisions a zero-balance USD wallet")
    void registrationAutomaticallyProvisionsUsdWallet() throws Exception {
        RegisteredUserSession alice = registerAndLogin("alice.wallet@example.com", "Alice Wallet");

        mockMvc.perform(get("/api/v1/wallets")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].currency").value("USD"))
                .andExpect(jsonPath("$[0].availableBalance").value(0))
                .andExpect(jsonPath("$[0].reservedBalance").value(0))
                .andExpect(jsonPath("$[0].totalBalance").value(0));

        mockMvc.perform(get("/api/v1/wallets/usd")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.totalBalance").value(0));

        assertLedgerConsistent(alice.userId(), "USD");
    }

    @Test
    @DisplayName("2. Deposit and withdrawal update balances atomically and persist immutable ledger")
    void depositAndWithdrawalPersistLedgerAndBalances() throws Exception {
        RegisteredUserSession alice = registerAndLogin("alice.ops@example.com", "Alice Ops");

        String depositBody = """
                {
                    "amount": 1000.2500,
                    "idempotencyKey": "dep-001",
                    "description": "Wire funding"
                }
                """;

        mockMvc.perform(post("/api/v1/wallets/USD/deposit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(depositBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotentReplay").value(false))
                .andExpect(jsonPath("$.wallet.availableBalance").value(1000.25))
                .andExpect(jsonPath("$.wallet.reservedBalance").value(0))
                .andExpect(jsonPath("$.wallet.totalBalance").value(1000.25))
                .andExpect(jsonPath("$.transaction.transactionType").value("DEPOSIT"))
                .andExpect(jsonPath("$.transaction.availableDelta").value(1000.25))
                .andExpect(jsonPath("$.transaction.availableBalanceAfter").value(1000.25));

        assertLedgerConsistent(alice.userId(), "USD");

        String withdrawBody = """
                {
                    "amount": 250.25,
                    "description": "Bank payout"
                }
                """;

        mockMvc.perform(post("/api/v1/wallets/USD/withdraw")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken())
                        .header("Idempotency-Key", "wd-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(withdrawBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotentReplay").value(false))
                .andExpect(jsonPath("$.wallet.availableBalance").value(750.0))
                .andExpect(jsonPath("$.wallet.totalBalance").value(750.0))
                .andExpect(jsonPath("$.transaction.transactionType").value("WITHDRAWAL"))
                .andExpect(jsonPath("$.transaction.availableDelta").value(-250.25))
                .andExpect(jsonPath("$.transaction.availableBalanceAfter").value(750.0));

        assertLedgerConsistent(alice.userId(), "USD");
    }

    @Test
    @DisplayName("3. Duplicate idempotency keys replay without double credit/debit and reject mismatched payloads")
    void duplicateIdempotencyKeysAreSafeAndConflictOnMismatch() throws Exception {
        RegisteredUserSession alice = registerAndLogin("alice.idem@example.com", "Alice Idem");

        String depositBody = """
                {
                    "amount": 500.00,
                    "idempotencyKey": "idem-dep-1",
                    "description": "Deposit"
                }
                """;

        MvcResult firstResult = mockMvc.perform(post("/api/v1/wallets/USD/deposit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(depositBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotentReplay").value(false))
                .andReturn();

        String firstTxId = objectMapper.readTree(firstResult.getResponse().getContentAsString())
                .get("transaction").get("transactionId").asString();

        // Exact replay
        mockMvc.perform(post("/api/v1/wallets/USD/deposit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(depositBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotentReplay").value(true))
                .andExpect(jsonPath("$.wallet.availableBalance").value(500.0))
                .andExpect(jsonPath("$.transaction.transactionId").value(firstTxId));

        // Same key with different amount -> 409 Conflict
        String mismatchedAmountBody = """
                {
                    "amount": 999.00,
                    "idempotencyKey": "idem-dep-1"
                }
                """;
        mockMvc.perform(post("/api/v1/wallets/USD/deposit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mismatchedAmountBody))
                .andExpect(status().isConflict());

        // Same key reused on withdrawal -> 409 Conflict
        String mismatchedOpBody = """
                {
                    "amount": 500.00,
                    "idempotencyKey": "idem-dep-1"
                }
                """;
        mockMvc.perform(post("/api/v1/wallets/USD/withdraw")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mismatchedOpBody))
                .andExpect(status().isConflict());

        // Valid withdrawal replay
        String withdrawBody = """
                {
                    "amount": 125.00,
                    "idempotencyKey": "idem-wd-1"
                }
                """;
        mockMvc.perform(post("/api/v1/wallets/USD/withdraw")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(withdrawBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotentReplay").value(false))
                .andExpect(jsonPath("$.wallet.availableBalance").value(375.0));

        mockMvc.perform(post("/api/v1/wallets/USD/withdraw")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(withdrawBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotentReplay").value(true))
                .andExpect(jsonPath("$.wallet.availableBalance").value(375.0));

        Wallet wallet = walletRepository.findByUserIdAndCurrency(alice.userId(), "USD").orElseThrow();
        assertEquals(2, walletTransactionRepository
                .findByWalletIdOrderByCreatedAtDescIdDesc(wallet.getId(), PageRequest.of(0, 20))
                .getTotalElements());
        assertLedgerConsistent(alice.userId(), "USD");
    }

    @Test
    @DisplayName("4. Insufficient balance and invalid amounts are rejected without mutating state")
    void insufficientBalanceAndInvalidAmountsRejected() throws Exception {
        RegisteredUserSession alice = registerAndLogin("alice.limits@example.com", "Alice Limits");
        walletService.deposit(alice.userId(), "USD", new BigDecimal("100.00"), "seed-1", "Seed");

        // Overdraft -> 422
        mockMvc.perform(post("/api/v1/wallets/USD/withdraw")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "amount": 100.0001,
                                    "idempotencyKey": "wd-over"
                                }
                                """))
                .andExpect(status().isUnprocessableContent());

        // Zero amount -> 400 with fieldErrors
        mockMvc.perform(post("/api/v1/wallets/USD/deposit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "amount": 0,
                                    "idempotencyKey": "dep-zero"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.amount").exists());

        // Excessive scale (>4 decimals) -> 400
        mockMvc.perform(post("/api/v1/wallets/USD/deposit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "amount": 10.12345,
                                    "idempotencyKey": "dep-scale"
                                }
                                """))
                .andExpect(status().isBadRequest());

        assertLedgerConsistent(alice.userId(), "USD");
    }

    @Test
    @DisplayName("5. Reserved balances cannot be withdrawn and release restores available balance")
    void reservedBalancesCannotBeWithdrawn() throws Exception {
        RegisteredUserSession alice = registerAndLogin("alice.reserve@example.com", "Alice Reserve");
        walletService.deposit(alice.userId(), "USD", new BigDecimal("500.00"), "seed-res", "Seed");
        walletService.reserveFunds(alice.userId(), "USD", new BigDecimal("350.00"), "ORDER", "ord-1", "Order lock");

        mockMvc.perform(get("/api/v1/wallets/USD")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableBalance").value(150.0))
                .andExpect(jsonPath("$.reservedBalance").value(350.0))
                .andExpect(jsonPath("$.totalBalance").value(500.0));

        // Attempt to withdraw 200 (exceeds available 150 even though total is 500)
        mockMvc.perform(post("/api/v1/wallets/USD/withdraw")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "amount": 200.00,
                                    "idempotencyKey": "wd-reserved"
                                }
                                """))
                .andExpect(status().isUnprocessableContent());

        // Release 100 -> available becomes 250, reserved becomes 250
        walletService.releaseFunds(alice.userId(), "USD", new BigDecimal("100.00"), "ORDER", "ord-1", "Partial cancel");

        // Now withdrawing 200 succeeds
        mockMvc.perform(post("/api/v1/wallets/USD/withdraw")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "amount": 200.00,
                                    "idempotencyKey": "wd-after-release"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.wallet.availableBalance").value(50.0))
                .andExpect(jsonPath("$.wallet.reservedBalance").value(250.0))
                .andExpect(jsonPath("$.wallet.totalBalance").value(300.0));

        assertLedgerConsistent(alice.userId(), "USD");
    }

    @Test
    @DisplayName("6. Paginated transaction history returns newest entries first and enforces bounds")
    void paginatedTransactionHistory() throws Exception {
        RegisteredUserSession alice = registerAndLogin("alice.history@example.com", "Alice History");
        walletService.deposit(alice.userId(), "USD", new BigDecimal("100.00"), "h1", "First");
        walletService.deposit(alice.userId(), "USD", new BigDecimal("200.00"), "h2", "Second");
        walletService.withdraw(alice.userId(), "USD", new BigDecimal("50.00"), "h3", "Third");

        mockMvc.perform(get("/api/v1/wallets/USD/transactions?page=0&size=2")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].description").value("Third"))
                .andExpect(jsonPath("$.items[1].description").value("Second"))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.last").value(false));

        mockMvc.perform(get("/api/v1/wallets/USD/transactions?page=1&size=2")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].description").value("First"))
                .andExpect(jsonPath("$.last").value(true));

        mockMvc.perform(get("/api/v1/wallets/USD/transactions?page=0&size=101")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.accessToken()))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("7. BOLA/IDOR and mass assignment protection isolate Alice and Bob wallets")
    void bolaAndMassAssignmentIsolationBetweenUsers() throws Exception {
        RegisteredUserSession alice = registerAndLogin("alice.bola@example.com", "Alice Bola");
        RegisteredUserSession bob = registerAndLogin("bob.bola@example.com", "Bob Bola");

        walletService.deposit(alice.userId(), "USD", new BigDecimal("750.00"), "alice-fund", "Alice funds");
        Wallet aliceWallet = walletRepository.findByUserIdAndCurrency(alice.userId(), "USD").orElseThrow();

        // Bob tries to pass Alice's userId and walletId in payload to steal/mutate Alice's funds
        String forgedPayload = """
                {
                    "userId": "%s",
                    "walletId": "%s",
                    "amount": 500.00,
                    "idempotencyKey": "bob-attack-1"
                }
                """.formatted(alice.userId(), aliceWallet.getId());

        // Withdrawal runs strictly against Bob's own 0.0000 wallet -> 422 Insufficient Funds
        mockMvc.perform(post("/api/v1/wallets/USD/withdraw")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bob.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(forgedPayload))
                .andExpect(status().isUnprocessableContent());

        // Deposit runs strictly against Bob's own wallet, leaving Alice untouched
        mockMvc.perform(post("/api/v1/wallets/USD/deposit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bob.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(forgedPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.wallet.availableBalance").value(500.0));

        // Bob's wallet list and transaction history only show Bob's wallet and transactions
        mockMvc.perform(get("/api/v1/wallets/USD/transactions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bob.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].idempotencyKey").value("bob-attack-1"));

        // Alice's balance and ledger remain completely unchanged
        Wallet aliceAfter = walletRepository.findByUserIdAndCurrency(alice.userId(), "USD").orElseThrow();
        assertEquals(0, new BigDecimal("750.0000").compareTo(aliceAfter.getAvailableBalance()));
        assertLedgerConsistent(alice.userId(), "USD");
        assertLedgerConsistent(bob.userId(), "USD");

        // Unauthenticated request returns 401 ApiErrorResponse
        mockMvc.perform(get("/api/v1/wallets/USD"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value("Authentication failed"));
    }

    @Test
    @DisplayName("8. Concurrent withdrawals serialize via pessimistic lock and never double-spend or go negative")
    void concurrentWithdrawalsPreventDoubleSpend() throws Exception {
        RegisteredUserSession alice = registerAndLogin("alice.concurrent@example.com", "Alice Concurrent");
        walletService.deposit(alice.userId(), "USD", new BigDecimal("100.00"), "seed-conc", "Seed");

        int threadCount = 10;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger insufficientFundsFailures = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < threadCount; i++) {
            final String key = "conc-wd-" + i;
            futures.add(executor.submit(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    walletService.withdraw(alice.userId(), "USD", new BigDecimal("30.00"), key, "Concurrent");
                    successes.incrementAndGet();
                } catch (InsufficientFundsException ex) {
                    insufficientFundsFailures.incrementAndGet();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    fail(ex);
                }
            }));
        }

        assertTrue(ready.await(10, TimeUnit.SECONDS));
        start.countDown();
        for (Future<?> future : futures) {
            future.get(15, TimeUnit.SECONDS);
        }
        executor.shutdown();

        assertEquals(3, successes.get());
        assertEquals(7, insufficientFundsFailures.get());

        Wallet finalWallet = walletRepository.findByUserIdAndCurrency(alice.userId(), "USD").orElseThrow();
        assertEquals(0, new BigDecimal("10.0000").compareTo(finalWallet.getAvailableBalance()));
        assertLedgerConsistent(alice.userId(), "USD");
    }

    @Test
    @DisplayName("9. Concurrent duplicate idempotency key withdrawals execute only once")
    void concurrentDuplicateIdempotencyKeyExecutesOnce() throws Exception {
        RegisteredUserSession alice = registerAndLogin("alice.concidem@example.com", "Alice ConcIdem");
        walletService.deposit(alice.userId(), "USD", new BigDecimal("100.00"), "seed-ci", "Seed");

        int threadCount = 8;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger freshExecutions = new AtomicInteger();
        AtomicInteger replays = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < threadCount; i++) {
            futures.add(executor.submit(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    var result = walletService.withdraw(
                            alice.userId(), "USD", new BigDecimal("40.00"), "shared-idem-key", "Shared"
                    );
                    if (result.idempotentReplay()) {
                        replays.incrementAndGet();
                    } else {
                        freshExecutions.incrementAndGet();
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    fail(ex);
                }
            }));
        }

        assertTrue(ready.await(10, TimeUnit.SECONDS));
        start.countDown();
        for (Future<?> future : futures) {
            future.get(15, TimeUnit.SECONDS);
        }
        executor.shutdown();

        assertEquals(1, freshExecutions.get());
        assertEquals(threadCount - 1, replays.get());

        Wallet finalWallet = walletRepository.findByUserIdAndCurrency(alice.userId(), "USD").orElseThrow();
        assertEquals(0, new BigDecimal("60.0000").compareTo(finalWallet.getAvailableBalance()));
        assertEquals(2, walletTransactionRepository
                .findByWalletIdOrderByCreatedAtDescIdDesc(finalWallet.getId(), PageRequest.of(0, 20))
                .getTotalElements());
        assertLedgerConsistent(alice.userId(), "USD");
    }
}
