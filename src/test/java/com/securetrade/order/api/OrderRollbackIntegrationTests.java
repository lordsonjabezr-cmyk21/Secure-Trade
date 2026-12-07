package com.securetrade.order.api;

import com.securetrade.holding.repository.AssetHoldingRepository;
import com.securetrade.holding.repository.AssetHoldingTransactionRepository;
import com.securetrade.identity.api.RegisterRequest;
import com.securetrade.identity.repository.UserRepository;
import com.securetrade.order.api.dto.PlaceOrderRequest;
import com.securetrade.order.domain.OrderSide;
import com.securetrade.order.domain.OrderStatus;
import com.securetrade.order.domain.OrderStatusHistory;
import com.securetrade.order.domain.OrderType;
import com.securetrade.order.repository.OrderRepository;
import com.securetrade.order.repository.OrderStatusHistoryRepository;
import com.securetrade.order.service.OrderService;
import com.securetrade.support.AbstractPostgresIntegrationTest;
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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class OrderRollbackIntegrationTests extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private WalletService walletService;

    @Autowired
    private WalletRepository walletRepository;

    @Autowired
    private WalletTransactionRepository walletTransactionRepository;

    @Autowired
    private AssetHoldingTransactionRepository assetHoldingTransactionRepository;

    @Autowired
    private AssetHoldingRepository assetHoldingRepository;

    @Autowired
    private OrderService orderService;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private MatchingJobRepository matchingJobRepository;

    @Autowired
    private TradeExecutionRepository tradeExecutionRepository;

    @Autowired
    private TradeRepository tradeRepository;

    @Autowired
    private AccountingJournalEntryRepository accountingJournalEntryRepository;

    @MockitoSpyBean
    private OrderStatusHistoryRepository orderStatusHistoryRepository;

    @BeforeEach
    @AfterEach
    void cleanDb() {
        reset(orderStatusHistoryRepository);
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
    }

    @Test
    @DisplayName("19. Mid-transaction failure rolls back wallet reservation, ledger, and order cleanly, and retry succeeds")
    void midTransactionFailureRollsBackAtomicallyAndRetrySucceeds() throws Exception {
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new RegisterRequest("alice.rollback@example.com", "SecureTrade@123", "Alice Rollback"))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID userId = UUID.fromString(objectMapper.readTree(reg.getResponse().getContentAsString()).get("id").asString());

        walletService.deposit(userId, "USD", new BigDecimal("1000.00"), "seed-rb", "Seed");

        // Force failure AFTER walletService.reserveFunds succeeds (on the PENDING -> OPEN history save)
        doThrow(new RuntimeException("Simulated persistence failure"))
                .when(orderStatusHistoryRepository)
                .saveAndFlush(argThat((OrderStatusHistory h) -> h != null && h.getToStatus() == OrderStatus.OPEN));

        PlaceOrderRequest request = new PlaceOrderRequest(
                "AAPL", OrderSide.BUY, OrderType.LIMIT,
                new BigDecimal("2.0"), new BigDecimal("100.00"), null
        );

        assertThrows(RuntimeException.class, () ->
                orderService.placeOrder(userId, request, "rollback-retry-key"));

        // Verify full rollback: wallet untouched, no RESERVE ledger row, no order row
        Wallet walletAfterRollback = walletRepository.findByUserIdAndCurrency(userId, "USD").orElseThrow();
        assertEquals(0, new BigDecimal("1000.0000").compareTo(walletAfterRollback.getAvailableBalance()));
        assertEquals(0, new BigDecimal("0.0000").compareTo(walletAfterRollback.getReservedBalance()));
        assertEquals(1, walletTransactionRepository
                .findByWalletIdOrderByCreatedAtDescIdDesc(walletAfterRollback.getId(), PageRequest.of(0, 20))
                .getTotalElements());
        assertEquals(0, orderRepository
                .findFilteredUserOrders(userId, null, null, null, PageRequest.of(0, 20))
                .getTotalElements());

        // Clear fault and retry with the exact same Idempotency-Key -> succeeds cleanly
        reset(orderStatusHistoryRepository);
        OrderService.OrderSubmissionResult retryResult =
                orderService.placeOrder(userId, request, "rollback-retry-key");

        assertFalse(retryResult.idempotentReplay());
        assertEquals(OrderStatus.OPEN, retryResult.order().status());

        Wallet walletAfterRetry = walletRepository.findByUserIdAndCurrency(userId, "USD").orElseThrow();
        assertEquals(0, new BigDecimal("799.8000").compareTo(walletAfterRetry.getAvailableBalance()));
        assertEquals(0, new BigDecimal("200.2000").compareTo(walletAfterRetry.getReservedBalance()));
        assertEquals(2, walletTransactionRepository
                .findByWalletIdOrderByCreatedAtDescIdDesc(walletAfterRetry.getId(), PageRequest.of(0, 20))
                .getTotalElements());
        assertEquals(1, orderRepository
                .findFilteredUserOrders(userId, null, null, null, PageRequest.of(0, 20))
                .getTotalElements());
    }
}
