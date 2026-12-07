package com.securetrade.wallet.service;

import com.securetrade.common.exception.DuplicateTransactionException;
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
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class WalletService {

    public static final String DEFAULT_CURRENCY = "USD";
    public static final int MAX_PAGE_SIZE = 100;

    private final WalletRepository walletRepository;
    private final WalletTransactionRepository walletTransactionRepository;

    public WalletService(
            WalletRepository walletRepository,
            WalletTransactionRepository walletTransactionRepository
    ) {
        this.walletRepository = walletRepository;
        this.walletTransactionRepository = walletTransactionRepository;
    }

    @Transactional
    public WalletResponse provisionDefaultWallet(User user) {
        if (user == null || user.getId() == null) {
            throw new IllegalArgumentException("Persisted user is required for wallet provisioning");
        }

        Optional<Wallet> existing = walletRepository.findByUserIdAndCurrency(user.getId(), DEFAULT_CURRENCY);
        if (existing.isPresent()) {
            return WalletResponse.from(existing.get());
        }

        Wallet saved = walletRepository.saveAndFlush(new Wallet(user, DEFAULT_CURRENCY));
        return WalletResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<WalletResponse> getUserWallets(UUID userId) {
        requireUserId(userId);
        return walletRepository.findAllByUserIdOrderByCurrencyAsc(userId)
                .stream()
                .map(WalletResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public WalletResponse getWallet(UUID userId, String currency) {
        requireUserId(userId);
        String normalizedCurrency = MoneyUtils.normalizeCurrency(currency);
        Wallet wallet = walletRepository.findByUserIdAndCurrency(userId, normalizedCurrency)
                .orElseThrow(WalletNotFoundException::new);
        return WalletResponse.from(wallet);
    }

    @Transactional
    public WalletOperationResponse deposit(
            UUID userId,
            String currency,
            BigDecimal rawAmount,
            String idempotencyKey,
            String description
    ) {
        requireUserId(userId);
        String normalizedCurrency = MoneyUtils.normalizeCurrency(currency);
        BigDecimal amount = MoneyUtils.normalizePositive(rawAmount);
        String normalizedKey = normalizeRequiredIdempotencyKey(idempotencyKey);
        String sanitizedDescription = sanitizeDescription(description, "Simulated deposit");

        Wallet wallet = lockOwnedWallet(userId, normalizedCurrency);

        Optional<WalletTransaction> existingTx =
                walletTransactionRepository.findByWalletIdAndIdempotencyKey(wallet.getId(), normalizedKey);
        if (existingTx.isPresent()) {
            return handleIdempotentReplay(wallet, existingTx.get(), WalletTransactionType.DEPOSIT, amount);
        }

        BigDecimal prevAvailable = wallet.getAvailableBalance();
        BigDecimal prevReserved = wallet.getReservedBalance();

        wallet.deposit(amount);
        verifyDelta(wallet.getAvailableBalance().subtract(prevAvailable), amount);
        verifyDelta(wallet.getReservedBalance(), prevReserved);

        Wallet savedWallet = walletRepository.saveAndFlush(wallet);
        WalletTransaction tx = WalletTransaction.record(
                savedWallet,
                WalletTransactionType.DEPOSIT,
                amount,
                amount,
                MoneyUtils.ZERO,
                "WALLET_DEPOSIT",
                normalizedKey,
                normalizedKey,
                sanitizedDescription
        );
        WalletTransaction savedTx = walletTransactionRepository.saveAndFlush(tx);

        return new WalletOperationResponse(
                WalletResponse.from(savedWallet),
                WalletTransactionResponse.from(savedTx, savedWallet.getCurrency()),
                false
        );
    }

    @Transactional
    public WalletOperationResponse withdraw(
            UUID userId,
            String currency,
            BigDecimal rawAmount,
            String idempotencyKey,
            String description
    ) {
        requireUserId(userId);
        String normalizedCurrency = MoneyUtils.normalizeCurrency(currency);
        BigDecimal amount = MoneyUtils.normalizePositive(rawAmount);
        String normalizedKey = normalizeRequiredIdempotencyKey(idempotencyKey);
        String sanitizedDescription = sanitizeDescription(description, "Simulated withdrawal");

        Wallet wallet = lockOwnedWallet(userId, normalizedCurrency);

        Optional<WalletTransaction> existingTx =
                walletTransactionRepository.findByWalletIdAndIdempotencyKey(wallet.getId(), normalizedKey);
        if (existingTx.isPresent()) {
            return handleIdempotentReplay(wallet, existingTx.get(), WalletTransactionType.WITHDRAWAL, amount);
        }

        BigDecimal prevAvailable = wallet.getAvailableBalance();
        BigDecimal prevReserved = wallet.getReservedBalance();

        wallet.withdraw(amount);
        verifyDelta(prevAvailable.subtract(wallet.getAvailableBalance()), amount);
        verifyDelta(wallet.getReservedBalance(), prevReserved);

        Wallet savedWallet = walletRepository.saveAndFlush(wallet);
        WalletTransaction tx = WalletTransaction.record(
                savedWallet,
                WalletTransactionType.WITHDRAWAL,
                amount,
                amount.negate(),
                MoneyUtils.ZERO,
                "WALLET_WITHDRAWAL",
                normalizedKey,
                normalizedKey,
                sanitizedDescription
        );
        WalletTransaction savedTx = walletTransactionRepository.saveAndFlush(tx);

        return new WalletOperationResponse(
                WalletResponse.from(savedWallet),
                WalletTransactionResponse.from(savedTx, savedWallet.getCurrency()),
                false
        );
    }

    @Transactional
    public WalletTransactionResponse reserveFunds(
            UUID userId,
            String currency,
            BigDecimal rawAmount,
            String referenceType,
            String referenceId,
            String description
    ) {
        requireUserId(userId);
        String normalizedCurrency = MoneyUtils.normalizeCurrency(currency);
        BigDecimal amount = MoneyUtils.normalizePositive(rawAmount);

        Wallet wallet = lockOwnedWallet(userId, normalizedCurrency);
        BigDecimal prevAvailable = wallet.getAvailableBalance();
        BigDecimal prevReserved = wallet.getReservedBalance();

        wallet.reserve(amount);
        verifyDelta(prevAvailable.subtract(wallet.getAvailableBalance()), amount);
        verifyDelta(wallet.getReservedBalance().subtract(prevReserved), amount);

        Wallet savedWallet = walletRepository.saveAndFlush(wallet);
        WalletTransaction tx = WalletTransaction.record(
                savedWallet,
                WalletTransactionType.RESERVE,
                amount,
                amount.negate(),
                amount,
                sanitizeReference(referenceType, "FUNDS_RESERVE"),
                sanitizeReference(referenceId, null),
                null,
                sanitizeDescription(description, "Funds reserved")
        );
        WalletTransaction savedTx = walletTransactionRepository.saveAndFlush(tx);
        return WalletTransactionResponse.from(savedTx, savedWallet.getCurrency());
    }

    @Transactional
    public WalletTransaction debitReservedForSettlement(
            Wallet lockedWallet,
            BigDecimal rawAmount,
            String referenceType,
            String referenceId,
            String description
    ) {
        Objects.requireNonNull(lockedWallet, "Locked wallet must not be null");
        BigDecimal amount = MoneyUtils.normalizePositive(rawAmount);
        BigDecimal prevReserved = lockedWallet.getReservedBalance();
        BigDecimal prevAvailable = lockedWallet.getAvailableBalance();

        lockedWallet.debitReserved(amount);
        verifyDelta(prevReserved.subtract(lockedWallet.getReservedBalance()), amount);
        verifyDelta(lockedWallet.getAvailableBalance(), prevAvailable);

        Wallet savedWallet = walletRepository.saveAndFlush(lockedWallet);
        WalletTransaction tx = WalletTransaction.record(
                savedWallet,
                WalletTransactionType.SETTLEMENT_DEBIT,
                amount,
                MoneyUtils.ZERO,
                amount.negate(),
                sanitizeReference(referenceType, "TRADE"),
                sanitizeReference(referenceId, null),
                null,
                sanitizeDescription(description, "Trade settlement debit")
        );
        return walletTransactionRepository.saveAndFlush(tx);
    }

    @Transactional
    public WalletTransaction releaseExcessReservationForSettlement(
            Wallet lockedWallet,
            BigDecimal rawAmount,
            String referenceType,
            String referenceId,
            String description
    ) {
        Objects.requireNonNull(lockedWallet, "Locked wallet must not be null");
        BigDecimal amount = MoneyUtils.normalizePositive(rawAmount);
        BigDecimal prevAvailable = lockedWallet.getAvailableBalance();
        BigDecimal prevReserved = lockedWallet.getReservedBalance();

        lockedWallet.release(amount);
        verifyDelta(lockedWallet.getAvailableBalance().subtract(prevAvailable), amount);
        verifyDelta(prevReserved.subtract(lockedWallet.getReservedBalance()), amount);

        Wallet savedWallet = walletRepository.saveAndFlush(lockedWallet);
        WalletTransaction tx = WalletTransaction.record(
                savedWallet,
                WalletTransactionType.RELEASE,
                amount,
                amount,
                amount.negate(),
                sanitizeReference(referenceType, "TRADE_EXCESS_RELEASE"),
                sanitizeReference(referenceId, null),
                null,
                sanitizeDescription(description, "Release unused order reservation")
        );
        return walletTransactionRepository.saveAndFlush(tx);
    }

    @Transactional
    public WalletTransaction creditSettlement(
            Wallet lockedWallet,
            BigDecimal rawAmount,
            String referenceType,
            String referenceId,
            String description
    ) {
        Objects.requireNonNull(lockedWallet, "Locked wallet must not be null");
        BigDecimal amount = MoneyUtils.normalizePositive(rawAmount);
        BigDecimal prevAvailable = lockedWallet.getAvailableBalance();
        BigDecimal prevReserved = lockedWallet.getReservedBalance();

        lockedWallet.deposit(amount);
        verifyDelta(lockedWallet.getAvailableBalance().subtract(prevAvailable), amount);
        verifyDelta(lockedWallet.getReservedBalance(), prevReserved);

        Wallet savedWallet = walletRepository.saveAndFlush(lockedWallet);
        WalletTransaction tx = WalletTransaction.record(
                savedWallet,
                WalletTransactionType.SETTLEMENT_CREDIT,
                amount,
                amount,
                MoneyUtils.ZERO,
                sanitizeReference(referenceType, "TRADE"),
                sanitizeReference(referenceId, null),
                null,
                sanitizeDescription(description, "Trade settlement credit")
        );
        return walletTransactionRepository.saveAndFlush(tx);
    }

    @Transactional
    public WalletTransactionResponse releaseFunds(
            UUID userId,
            String currency,
            BigDecimal rawAmount,
            String referenceType,
            String referenceId,
            String description
    ) {
        requireUserId(userId);
        String normalizedCurrency = MoneyUtils.normalizeCurrency(currency);
        BigDecimal amount = MoneyUtils.normalizePositive(rawAmount);

        Wallet wallet = lockOwnedWallet(userId, normalizedCurrency);
        BigDecimal prevAvailable = wallet.getAvailableBalance();
        BigDecimal prevReserved = wallet.getReservedBalance();

        wallet.release(amount);
        verifyDelta(wallet.getAvailableBalance().subtract(prevAvailable), amount);
        verifyDelta(prevReserved.subtract(wallet.getReservedBalance()), amount);

        Wallet savedWallet = walletRepository.saveAndFlush(wallet);
        WalletTransaction tx = WalletTransaction.record(
                savedWallet,
                WalletTransactionType.RELEASE,
                amount,
                amount,
                amount.negate(),
                sanitizeReference(referenceType, "FUNDS_RELEASE"),
                sanitizeReference(referenceId, null),
                null,
                sanitizeDescription(description, "Funds released")
        );
        WalletTransaction savedTx = walletTransactionRepository.saveAndFlush(tx);
        return WalletTransactionResponse.from(savedTx, savedWallet.getCurrency());
    }

    @Transactional(readOnly = true)
    public PagedResponse<WalletTransactionResponse> getTransactions(
            UUID userId,
            String currency,
            int page,
            int size
    ) {
        requireUserId(userId);
        if (page < 0) {
            throw new IllegalArgumentException("Page index must not be negative");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("Page size must be between 1 and " + MAX_PAGE_SIZE);
        }

        String normalizedCurrency = MoneyUtils.normalizeCurrency(currency);
        Wallet wallet = walletRepository.findByUserIdAndCurrency(userId, normalizedCurrency)
                .orElseThrow(WalletNotFoundException::new);

        Page<WalletTransactionResponse> txPage = walletTransactionRepository
                .findByWalletIdOrderByCreatedAtDescIdDesc(wallet.getId(), PageRequest.of(page, size))
                .map(tx -> WalletTransactionResponse.from(tx, wallet.getCurrency()));

        return PagedResponse.from(txPage);
    }

    private Wallet lockOwnedWallet(UUID userId, String normalizedCurrency) {
        return walletRepository.findByUserIdAndCurrencyForUpdate(userId, normalizedCurrency)
                .orElseThrow(WalletNotFoundException::new);
    }

    private WalletOperationResponse handleIdempotentReplay(
            Wallet wallet,
            WalletTransaction existing,
            WalletTransactionType expectedType,
            BigDecimal expectedAmount
    ) {
        if (existing.getTransactionType() != expectedType
                || existing.getAmount().compareTo(expectedAmount) != 0) {
            throw new DuplicateTransactionException(
                    "Idempotency key has already been used with different operation parameters"
            );
        }

        return new WalletOperationResponse(
                WalletResponse.from(wallet),
                WalletTransactionResponse.from(existing, wallet.getCurrency()),
                true
        );
    }

    private void requireUserId(UUID userId) {
        if (userId == null) {
            throw new IllegalArgumentException("Authenticated user ID is required");
        }
    }

    private String normalizeRequiredIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency key is required");
        }
        String trimmed = idempotencyKey.trim();
        if (trimmed.length() > 100) {
            throw new IllegalArgumentException("Idempotency key must not exceed 100 characters");
        }
        return trimmed;
    }

    private String sanitizeDescription(String description, String fallback) {
        if (description == null || description.isBlank()) {
            return fallback;
        }
        String trimmed = description.trim();
        return trimmed.length() > 255 ? trimmed.substring(0, 255) : trimmed;
    }

    private String sanitizeReference(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return value.trim();
    }

    private void verifyDelta(BigDecimal actual, BigDecimal expected) {
        if (Objects.requireNonNull(actual).compareTo(Objects.requireNonNull(expected)) != 0) {
            throw new IllegalStateException("Wallet ledger consistency invariant failed");
        }
    }
}
