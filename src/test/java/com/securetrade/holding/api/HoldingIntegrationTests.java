package com.securetrade.holding.api;

import com.securetrade.asset.domain.Asset;
import com.securetrade.asset.repository.AssetRepository;
import com.securetrade.holding.domain.AssetHolding;
import com.securetrade.holding.domain.AssetHoldingTransaction;
import com.securetrade.holding.repository.AssetHoldingRepository;
import com.securetrade.holding.repository.AssetHoldingTransactionRepository;
import com.securetrade.holding.service.AssetHoldingService;
import com.securetrade.identity.api.LoginRequest;
import com.securetrade.identity.api.RegisterRequest;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.domain.UserRole;
import com.securetrade.identity.repository.UserRepository;
import com.securetrade.security.JwtService;
import com.securetrade.support.AbstractPostgresIntegrationTest;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class HoldingIntegrationTests extends AbstractPostgresIntegrationTest {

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
    private AssetHoldingRepository assetHoldingRepository;

    @Autowired
    private AssetHoldingTransactionRepository assetHoldingTransactionRepository;

    @Autowired
    private AssetHoldingService assetHoldingService;

    @Autowired
    private com.securetrade.wallet.repository.WalletTransactionRepository walletTransactionRepository;

    @Autowired
    private com.securetrade.wallet.repository.WalletRepository walletRepository;

    @BeforeEach
    @AfterEach
    void cleanDb() {
        assetHoldingTransactionRepository.deleteAllInBatch();
        assetHoldingRepository.deleteAllInBatch();
        walletTransactionRepository.deleteAllInBatch();
        walletRepository.deleteAllInBatch();
        userRepository.deleteAllInBatch();
    }

    private record UserSession(UUID id, String token) {
    }

    private UserSession registerUser(String email, String name) throws Exception {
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
        return new UserSession(admin.getId(), jwtService.generateToken(admin));
    }

    @Test
    @DisplayName("1. ADMIN can credit user holdings idempotently and record immutable CREDIT ledger with admin identity")
    void adminCreditHoldingAndIdempotency() throws Exception {
        UserSession alice = registerUser("alice.holding@example.com", "Alice Holding");
        UserSession admin = createAdmin("admin.holding@example.com");

        String body = """
                {
                    "userId": "%s",
                    "assetSymbol": "AAPL",
                    "quantity": 12.5000,
                    "reason": "Initial portfolio funding"
                }
                """.formatted(alice.id());

        mockMvc.perform(post("/api/v1/admin/holdings/credit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.token())
                        .header("Idempotency-Key", "adm-hold-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotentReplay").value(false))
                .andExpect(jsonPath("$.holding.assetSymbol").value("AAPL"))
                .andExpect(jsonPath("$.holding.availableQuantity").value(12.5))
                .andExpect(jsonPath("$.holding.reservedQuantity").value(0))
                .andExpect(jsonPath("$.holding.totalQuantity").value(12.5))
                .andExpect(jsonPath("$.transaction.transactionType").value("CREDIT"))
                .andExpect(jsonPath("$.transaction.performedByUserId").value(admin.id().toString()))
                .andExpect(jsonPath("$.transaction.description").value("Initial portfolio funding"));

        // Replay same key -> idempotentReplay = true
        mockMvc.perform(post("/api/v1/admin/holdings/credit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.token())
                        .header("Idempotency-Key", "adm-hold-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotentReplay").value(true))
                .andExpect(jsonPath("$.holding.availableQuantity").value(12.5));

        // Reuse key with different quantity -> 409 Conflict
        String mismatchBody = """
                {
                    "userId": "%s",
                    "assetSymbol": "AAPL",
                    "quantity": 99.0000,
                    "reason": "Mismatch"
                }
                """.formatted(alice.id());
        mockMvc.perform(post("/api/v1/admin/holdings/credit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.token())
                        .header("Idempotency-Key", "adm-hold-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mismatchBody))
                .andExpect(status().isConflict());

        // Alice inspects her holdings & ledger
        mockMvc.perform(get("/api/v1/holdings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].assetSymbol").value("AAPL"))
                .andExpect(jsonPath("$[0].availableQuantity").value(12.5));

        mockMvc.perform(get("/api/v1/holdings/AAPL/transactions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].performedByUserId").value(admin.id().toString()));
    }

    @Test
    @DisplayName("2. Ordinary USER cannot credit their own or another user's holdings (403 Forbidden)")
    void regularUserCannotCreditHoldings() throws Exception {
        UserSession alice = registerUser("alice.selfcredit@example.com", "Alice");

        String body = """
                {
                    "userId": "%s",
                    "assetSymbol": "BTC",
                    "quantity": 100.0,
                    "reason": "Self mint attempt"
                }
                """.formatted(alice.id());

        mockMvc.perform(post("/api/v1/admin/holdings/credit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token())
                        .header("Idempotency-Key", "self-mint-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/holdings/BTC")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + alice.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableQuantity").value(0));
    }

    @Test
    @DisplayName("3. Concurrent first-time admin credits serialize cleanly without unique constraint collisions")
    void concurrentFirstTimeHoldingCreditsSerializeCleanly() throws Exception {
        UserSession alice = registerUser("alice.conchold@example.com", "Alice Conc");
        UserSession admin = createAdmin("admin.conchold@example.com");

        int threads = 6;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            final String key = "conc-credit-" + i;
            futures.add(executor.submit(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    assetHoldingService.adminCreditHolding(
                            admin.id(), alice.id(), "BTC", new BigDecimal("0.25"), "Batch credit", key
                    );
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    fail(e);
                }
            }));
        }

        assertTrue(ready.await(10, TimeUnit.SECONDS));
        start.countDown();
        for (Future<?> f : futures) {
            f.get(15, TimeUnit.SECONDS);
        }
        executor.shutdown();

        Asset btc = assetRepository.findBySymbolIgnoreCase("BTC").orElseThrow();
        AssetHolding holding = assetHoldingRepository.findByUserIdAndAssetId(alice.id(), btc.getId()).orElseThrow();
        assertEquals(0, new BigDecimal("1.50000000").compareTo(holding.getAvailableQuantity()));

        List<AssetHoldingTransaction> txs = assetHoldingTransactionRepository
                .findByHoldingIdOrderByCreatedAtDescIdDesc(holding.getId(), PageRequest.of(0, 20))
                .getContent();
        assertEquals(threads, txs.size());
    }
}
