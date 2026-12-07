package com.securetrade.wallet.service;

import com.securetrade.common.exception.DuplicateTransactionException;
import com.securetrade.common.exception.InsufficientFundsException;
import com.securetrade.common.exception.WalletNotFoundException;
import com.securetrade.common.response.PagedResponse;
import com.securetrade.common.util.MoneyUtils;
import com.securetrade.identity.domain.User;
import com.securetrade.wallet.api.dto.WalletOperationResponse;
import com.securetrade.wallet.api.dto.WalletResponse;
import com.securetrade.wallet.api.dto.WalletTransactionResponse;
import com.securetrade.wallet.domain.Wallet;
import com.securetrade.wallet.domain.WalletTransaction;
import com.securetrade.wallet.domain.WalletTransactionType;
import com.securetrade.wallet.repository.WalletRepository;
import com.securetrade.wallet.repository.WalletTransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class WalletServiceTests {

    private static final UUID USER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID WALLET_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private WalletRepository walletRepository;
    private WalletTransactionRepository walletTransactionRepository;
    private WalletService walletService;
    private User user;

    @BeforeEach
    void setUp() {
        walletRepository = mock(WalletRepository.class);
        walletTransactionRepository = mock(WalletTransactionRepository.class);
        walletService = new WalletService(walletRepository, walletTransactionRepository);

        user = new User("alice@example.com", "hashed", "Alice");
        ReflectionTestUtils.setField(user, "id", USER_ID);
    }

    private Wallet createPersistedWallet() {
        Wallet wallet = new Wallet(user, "USD");
        ReflectionTestUtils.setField(wallet, "id", WALLET_ID);
        ReflectionTestUtils.setField(wallet, "createdAt", OffsetDateTime.now());
        ReflectionTestUtils.setField(wallet, "updatedAt", OffsetDateTime.now());
        return wallet;
    }

    @Test
    @DisplayName("provisionDefaultWallet creates USD wallet when absent and returns existing when present")
    void provisionDefaultWalletIsIdempotent() {
        Wallet existing = createPersistedWallet();
        when(walletRepository.findByUserIdAndCurrency(USER_ID, "USD"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(existing));
        when(walletRepository.saveAndFlush(any(Wallet.class))).thenReturn(existing);

        WalletResponse first = walletService.provisionDefaultWallet(user);
        WalletResponse second = walletService.provisionDefaultWallet(user);

        assertEquals("USD", first.currency());
        assertEquals(WALLET_ID, second.walletId());
        verify(walletRepository, times(1)).saveAndFlush(any(Wallet.class));
    }

    @Test
    @DisplayName("deposit locks wallet, updates balance, and records immutable ledger transaction")
    void depositUpdatesWalletAndWritesLedger() {
        Wallet wallet = createPersistedWallet();
        when(walletRepository.findByUserIdAndCurrencyForUpdate(USER_ID, "USD"))
                .thenReturn(Optional.of(wallet));
        when(walletTransactionRepository.findByWalletIdAndIdempotencyKey(WALLET_ID, "dep-1"))
                .thenReturn(Optional.empty());
        when(walletRepository.saveAndFlush(wallet)).thenReturn(wallet);
        when(walletTransactionRepository.saveAndFlush(any(WalletTransaction.class)))
                .thenAnswer(invocation -> {
                    WalletTransaction tx = invocation.getArgument(0);
                    ReflectionTestUtils.setField(tx, "id", UUID.randomUUID());
                    ReflectionTestUtils.setField(tx, "createdAt", OffsetDateTime.now());
                    return tx;
                });

        WalletOperationResponse response = walletService.deposit(
                USER_ID, "usd", new BigDecimal("250.50"), "dep-1", "Initial funding"
        );

        assertFalse(response.idempotentReplay());
        assertEquals(new BigDecimal("250.5000"), response.wallet().availableBalance());
        assertEquals(new BigDecimal("0.0000"), response.wallet().reservedBalance());
        assertEquals(new BigDecimal("250.5000"), response.wallet().totalBalance());
        assertEquals(WalletTransactionType.DEPOSIT, response.transaction().transactionType());
        assertEquals(new BigDecimal("250.5000"), response.transaction().availableDelta());
        assertEquals(new BigDecimal("250.5000"), response.transaction().availableBalanceAfter());
        verify(walletRepository).saveAndFlush(wallet);
        verify(walletTransactionRepository).saveAndFlush(any(WalletTransaction.class));
    }

    @Test
    @DisplayName("deposit with duplicate idempotency key and matching payload replays without mutating balance")
    void depositIdempotentReplayReturnsExistingTransaction() {
        Wallet wallet = createPersistedWallet();
        wallet.deposit(new BigDecimal("100.00"));
        WalletTransaction existingTx = WalletTransaction.record(
                wallet,
                WalletTransactionType.DEPOSIT,
                new BigDecimal("100.00"),
                new BigDecimal("100.00"),
                MoneyUtils.ZERO,
                "WALLET_DEPOSIT",
                "dep-1",
                "dep-1",
                "Initial"
        );
        ReflectionTestUtils.setField(existingTx, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(existingTx, "createdAt", OffsetDateTime.now());

        when(walletRepository.findByUserIdAndCurrencyForUpdate(USER_ID, "USD"))
                .thenReturn(Optional.of(wallet));
        when(walletTransactionRepository.findByWalletIdAndIdempotencyKey(WALLET_ID, "dep-1"))
                .thenReturn(Optional.of(existingTx));

        WalletOperationResponse replay = walletService.deposit(
                USER_ID, "USD", new BigDecimal("100.0"), "dep-1", "Retry"
        );

        assertTrue(replay.idempotentReplay());
        assertEquals(new BigDecimal("100.0000"), replay.wallet().availableBalance());
        assertEquals(existingTx.getId(), replay.transaction().transactionId());
        verify(walletRepository, never()).saveAndFlush(any());
        verify(walletTransactionRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("Reusing idempotency key with different amount or operation throws DuplicateTransactionException")
    void mismatchedIdempotencyKeyThrowsConflict() {
        Wallet wallet = createPersistedWallet();
        wallet.deposit(new BigDecimal("100.00"));
        WalletTransaction existingTx = WalletTransaction.record(
                wallet,
                WalletTransactionType.DEPOSIT,
                new BigDecimal("100.00"),
                new BigDecimal("100.00"),
                MoneyUtils.ZERO,
                "WALLET_DEPOSIT",
                "key-1",
                "key-1",
                "Initial"
        );

        when(walletRepository.findByUserIdAndCurrencyForUpdate(USER_ID, "USD"))
                .thenReturn(Optional.of(wallet));
        when(walletTransactionRepository.findByWalletIdAndIdempotencyKey(WALLET_ID, "key-1"))
                .thenReturn(Optional.of(existingTx));

        assertThrows(DuplicateTransactionException.class, () ->
                walletService.deposit(USER_ID, "USD", new BigDecimal("50.00"), "key-1", "Different amount"));

        assertThrows(DuplicateTransactionException.class, () ->
                walletService.withdraw(USER_ID, "USD", new BigDecimal("100.00"), "key-1", "Different type"));
    }

    @Test
    @DisplayName("withdraw blocks overdraft and reserved balance withdrawal")
    void withdrawRejectsInsufficientAvailableBalance() {
        Wallet wallet = createPersistedWallet();
        wallet.deposit(new BigDecimal("200.00"));
        wallet.reserve(new BigDecimal("150.00"));

        when(walletRepository.findByUserIdAndCurrencyForUpdate(USER_ID, "USD"))
                .thenReturn(Optional.of(wallet));
        when(walletTransactionRepository.findByWalletIdAndIdempotencyKey(WALLET_ID, "wd-1"))
                .thenReturn(Optional.empty());

        assertThrows(InsufficientFundsException.class, () ->
                walletService.withdraw(USER_ID, "USD", new BigDecimal("60.00"), "wd-1", "Too much"));

        verify(walletRepository, never()).saveAndFlush(any());
        verify(walletTransactionRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("reserveFunds and releaseFunds record RESERVE and RELEASE ledger entries")
    void reserveAndReleaseRecordTransactions() {
        Wallet wallet = createPersistedWallet();
        wallet.deposit(new BigDecimal("300.00"));

        when(walletRepository.findByUserIdAndCurrencyForUpdate(USER_ID, "USD"))
                .thenReturn(Optional.of(wallet));
        when(walletRepository.saveAndFlush(wallet)).thenReturn(wallet);
        when(walletTransactionRepository.saveAndFlush(any(WalletTransaction.class)))
                .thenAnswer(invocation -> {
                    WalletTransaction tx = invocation.getArgument(0);
                    ReflectionTestUtils.setField(tx, "id", UUID.randomUUID());
                    ReflectionTestUtils.setField(tx, "createdAt", OffsetDateTime.now());
                    return tx;
                });

        WalletTransactionResponse reserveTx = walletService.reserveFunds(
                USER_ID, "USD", new BigDecimal("120.00"), "ORDER", "ord-1", "Buy order lock"
        );
        assertEquals(WalletTransactionType.RESERVE, reserveTx.transactionType());
        assertEquals(new BigDecimal("-120.0000"), reserveTx.availableDelta());
        assertEquals(new BigDecimal("120.0000"), reserveTx.reservedDelta());
        assertEquals(new BigDecimal("180.0000"), reserveTx.availableBalanceAfter());
        assertEquals(new BigDecimal("120.0000"), reserveTx.reservedBalanceAfter());

        WalletTransactionResponse releaseTx = walletService.releaseFunds(
                USER_ID, "USD", new BigDecimal("120.00"), "ORDER", "ord-1", "Order cancelled"
        );
        assertEquals(WalletTransactionType.RELEASE, releaseTx.transactionType());
        assertEquals(new BigDecimal("120.0000"), releaseTx.availableDelta());
        assertEquals(new BigDecimal("-120.0000"), releaseTx.reservedDelta());
        assertEquals(new BigDecimal("300.0000"), releaseTx.availableBalanceAfter());
        assertEquals(new BigDecimal("0.0000"), releaseTx.reservedBalanceAfter());
    }

    @Test
    @DisplayName("Missing wallet throws WalletNotFoundException")
    void missingWalletThrowsNotFound() {
        when(walletRepository.findByUserIdAndCurrency("USER_ID".length() == 7 ? USER_ID : USER_ID, "EUR"))
                .thenReturn(Optional.empty());
        when(walletRepository.findByUserIdAndCurrencyForUpdate(USER_ID, "EUR"))
                .thenReturn(Optional.empty());

        assertThrows(WalletNotFoundException.class, () -> walletService.getWallet(USER_ID, "EUR"));
        assertThrows(WalletNotFoundException.class, () ->
                walletService.deposit(USER_ID, "EUR", new BigDecimal("10"), "k1", null));
    }

    @Test
    @DisplayName("getTransactions validates pagination bounds and returns paginated ledger")
    void getTransactionsValidatesPagination() {
        Wallet wallet = createPersistedWallet();
        when(walletRepository.findByUserIdAndCurrency(USER_ID, "USD")).thenReturn(Optional.of(wallet));
        when(walletTransactionRepository.findByWalletIdOrderByCreatedAtDescIdDesc(WALLET_ID, PageRequest.of(0, 10)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 10), 0));

        assertThrows(IllegalArgumentException.class, () -> walletService.getTransactions(USER_ID, "USD", -1, 10));
        assertThrows(IllegalArgumentException.class, () -> walletService.getTransactions(USER_ID, "USD", 0, 0));
        assertThrows(IllegalArgumentException.class, () -> walletService.getTransactions(USER_ID, "USD", 0, 101));

        PagedResponse<WalletTransactionResponse> page = walletService.getTransactions(USER_ID, "USD", 0, 10);
        assertEquals(0, page.page());
        assertEquals(10, page.size());
        assertTrue(page.items().isEmpty());
    }
}
