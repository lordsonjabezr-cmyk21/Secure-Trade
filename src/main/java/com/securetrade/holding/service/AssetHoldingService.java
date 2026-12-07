package com.securetrade.holding.service;

import com.securetrade.asset.domain.Asset;
import com.securetrade.asset.repository.AssetRepository;
import com.securetrade.common.exception.*;
import com.securetrade.common.response.PagedResponse;
import com.securetrade.holding.api.dto.AssetHoldingOperationResponse;
import com.securetrade.holding.api.dto.AssetHoldingResponse;
import com.securetrade.holding.api.dto.AssetHoldingTransactionResponse;
import com.securetrade.holding.domain.AssetHolding;
import com.securetrade.holding.domain.AssetHoldingTransaction;
import com.securetrade.holding.domain.AssetHoldingTransactionType;
import com.securetrade.holding.repository.AssetHoldingRepository;
import com.securetrade.holding.repository.AssetHoldingTransactionRepository;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.repository.UserRepository;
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
public class AssetHoldingService {

    public static final int MAX_PAGE_SIZE = 100;

    private final AssetHoldingRepository assetHoldingRepository;
    private final AssetHoldingTransactionRepository assetHoldingTransactionRepository;
    private final AssetRepository assetRepository;
    private final UserRepository userRepository;

    public AssetHoldingService(
            AssetHoldingRepository assetHoldingRepository,
            AssetHoldingTransactionRepository assetHoldingTransactionRepository,
            AssetRepository assetRepository,
            UserRepository userRepository
    ) {
        this.assetHoldingRepository = assetHoldingRepository;
        this.assetHoldingTransactionRepository = assetHoldingTransactionRepository;
        this.assetRepository = assetRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public List<AssetHoldingResponse> getUserHoldings(UUID userId) {
        requireNonNullId(userId, "Authenticated user ID is required");
        return assetHoldingRepository.findAllByUserIdOrderByAssetSymbolAsc(userId)
                .stream()
                .map(AssetHoldingResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public AssetHoldingResponse getUserHolding(UUID userId, String assetSymbol) {
        requireNonNullId(userId, "Authenticated user ID is required");
        String normalizedSymbol = Asset.normalizeSymbol(assetSymbol);
        Asset asset = assetRepository.findBySymbolIgnoreCase(normalizedSymbol)
                .orElseThrow(AssetNotFoundException::new);

        return assetHoldingRepository.findByUserIdAndAssetId(userId, asset.getId())
                .map(AssetHoldingResponse::from)
                .orElseGet(() -> AssetHoldingResponse.emptyFor(asset));
    }

    @Transactional(readOnly = true)
    public PagedResponse<AssetHoldingTransactionResponse> getTransactions(
            UUID userId,
            String assetSymbol,
            int page,
            int size
    ) {
        requireNonNullId(userId, "Authenticated user ID is required");
        if (page < 0) {
            throw new IllegalArgumentException("Page index must not be negative");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("Page size must be between 1 and " + MAX_PAGE_SIZE);
        }

        String normalizedSymbol = Asset.normalizeSymbol(assetSymbol);
        Asset asset = assetRepository.findBySymbolIgnoreCase(normalizedSymbol)
                .orElseThrow(AssetNotFoundException::new);

        Optional<AssetHolding> holdingOpt = assetHoldingRepository.findByUserIdAndAssetId(userId, asset.getId());
        if (holdingOpt.isEmpty()) {
            return new PagedResponse<>(List.of(), page, size, 0, 0, true);
        }

        AssetHolding holding = holdingOpt.get();
        Page<AssetHoldingTransactionResponse> txPage = assetHoldingTransactionRepository
                .findByHoldingIdOrderByCreatedAtDescIdDesc(holding.getId(), PageRequest.of(page, size))
                .map(tx -> AssetHoldingTransactionResponse.from(tx, asset.getSymbol()));

        return PagedResponse.from(txPage);
    }

    @Transactional
    public AssetHoldingOperationResponse adminCreditHolding(
            UUID adminUserId,
            UUID targetUserId,
            String assetSymbol,
            BigDecimal rawQuantity,
            String reason,
            String idempotencyKey
    ) {
        requireNonNullId(adminUserId, "Administrator ID is required");
        requireNonNullId(targetUserId, "Target user ID is required");

        String normalizedSymbol = Asset.normalizeSymbol(assetSymbol);
        String normalizedKey = normalizeRequiredIdempotencyKey(idempotencyKey);
        String normalizedReason = normalizeReason(reason);

        Asset asset = assetRepository.findBySymbolIgnoreCase(normalizedSymbol)
                .orElseThrow(AssetNotFoundException::new);

        asset.normalizeOrderQuantity(rawQuantity);
        BigDecimal storageQuantity = AssetHolding.normalizeQuantityForStorage(rawQuantity);

        AssetHolding holding = lockOrCreateHolding(targetUserId, asset);

        Optional<AssetHoldingTransaction> existingTx =
                assetHoldingTransactionRepository.findByHoldingIdAndIdempotencyKey(holding.getId(), normalizedKey);
        if (existingTx.isPresent()) {
            AssetHoldingTransaction existing = existingTx.get();
            if (existing.getTransactionType() != AssetHoldingTransactionType.CREDIT
                    || existing.getQuantity().compareTo(storageQuantity) != 0) {
                throw new DuplicateTransactionException(
                        "Idempotency key has already been used with different operation parameters"
                );
            }
            return new AssetHoldingOperationResponse(
                    AssetHoldingResponse.from(holding),
                    AssetHoldingTransactionResponse.from(existing, asset.getSymbol()),
                    true
            );
        }

        BigDecimal prevAvailable = holding.getAvailableQuantity();
        BigDecimal prevReserved = holding.getReservedQuantity();

        holding.credit(storageQuantity);
        verifyDelta(holding.getAvailableQuantity().subtract(prevAvailable), storageQuantity);
        verifyDelta(holding.getReservedQuantity(), prevReserved);

        AssetHolding savedHolding = assetHoldingRepository.saveAndFlush(holding);
        AssetHoldingTransaction tx = AssetHoldingTransaction.record(
                savedHolding,
                AssetHoldingTransactionType.CREDIT,
                storageQuantity,
                storageQuantity,
                AssetHolding.ZERO,
                adminUserId,
                "ADMIN_CREDIT",
                adminUserId.toString(),
                normalizedKey,
                normalizedReason
        );
        AssetHoldingTransaction savedTx = assetHoldingTransactionRepository.saveAndFlush(tx);

        return new AssetHoldingOperationResponse(
                AssetHoldingResponse.from(savedHolding),
                AssetHoldingTransactionResponse.from(savedTx, asset.getSymbol()),
                false
        );
    }

    @Transactional
    public AssetHoldingTransactionResponse reserveAsset(
            UUID userId,
            UUID assetId,
            BigDecimal rawQuantity,
            String referenceType,
            String referenceId,
            String description
    ) {
        requireNonNullId(userId, "User ID is required");
        requireNonNullId(assetId, "Asset ID is required");
        BigDecimal storageQuantity = AssetHolding.normalizeQuantityForStorage(rawQuantity);

        AssetHolding holding = assetHoldingRepository.findByUserIdAndAssetIdForUpdate(userId, assetId)
                .orElseThrow(() -> new InsufficientFundsException("Insufficient available asset holdings"));

        BigDecimal prevAvailable = holding.getAvailableQuantity();
        BigDecimal prevReserved = holding.getReservedQuantity();

        holding.reserve(storageQuantity);
        verifyDelta(prevAvailable.subtract(holding.getAvailableQuantity()), storageQuantity);
        verifyDelta(holding.getReservedQuantity().subtract(prevReserved), storageQuantity);

        AssetHolding savedHolding = assetHoldingRepository.saveAndFlush(holding);
        AssetHoldingTransaction tx = AssetHoldingTransaction.record(
                savedHolding,
                AssetHoldingTransactionType.RESERVE,
                storageQuantity,
                storageQuantity.negate(),
                storageQuantity,
                userId,
                referenceType,
                referenceId,
                null,
                description
        );
        AssetHoldingTransaction savedTx = assetHoldingTransactionRepository.saveAndFlush(tx);
        return AssetHoldingTransactionResponse.from(savedTx, savedHolding.getAsset().getSymbol());
    }

    @Transactional
    public AssetHoldingTransaction debitReservedForSettlement(
            AssetHolding lockedHolding,
            BigDecimal rawQuantity,
            UUID actorUserId,
            String referenceType,
            String referenceId,
            String description
    ) {
        Objects.requireNonNull(lockedHolding, "Locked holding must not be null");
        BigDecimal storageQuantity = AssetHolding.normalizeQuantityForStorage(rawQuantity);
        BigDecimal prevAvailable = lockedHolding.getAvailableQuantity();
        BigDecimal prevReserved = lockedHolding.getReservedQuantity();

        lockedHolding.debitReserved(storageQuantity);
        verifyDelta(prevReserved.subtract(lockedHolding.getReservedQuantity()), storageQuantity);
        verifyDelta(lockedHolding.getAvailableQuantity(), prevAvailable);

        AssetHolding savedHolding = assetHoldingRepository.saveAndFlush(lockedHolding);
        AssetHoldingTransaction tx = AssetHoldingTransaction.record(
                savedHolding,
                AssetHoldingTransactionType.SETTLEMENT_DEBIT,
                storageQuantity,
                AssetHolding.ZERO,
                storageQuantity.negate(),
                actorUserId,
                referenceType,
                referenceId,
                null,
                description
        );
        return assetHoldingTransactionRepository.saveAndFlush(tx);
    }

    @Transactional
    public AssetHoldingTransaction creditSettlement(
            AssetHolding lockedHolding,
            BigDecimal rawQuantity,
            UUID actorUserId,
            String referenceType,
            String referenceId,
            String description
    ) {
        Objects.requireNonNull(lockedHolding, "Locked holding must not be null");
        BigDecimal storageQuantity = AssetHolding.normalizeQuantityForStorage(rawQuantity);
        BigDecimal prevAvailable = lockedHolding.getAvailableQuantity();
        BigDecimal prevReserved = lockedHolding.getReservedQuantity();

        lockedHolding.credit(storageQuantity);
        verifyDelta(lockedHolding.getAvailableQuantity().subtract(prevAvailable), storageQuantity);
        verifyDelta(lockedHolding.getReservedQuantity(), prevReserved);

        AssetHolding savedHolding = assetHoldingRepository.saveAndFlush(lockedHolding);
        AssetHoldingTransaction tx = AssetHoldingTransaction.record(
                savedHolding,
                AssetHoldingTransactionType.SETTLEMENT_CREDIT,
                storageQuantity,
                storageQuantity,
                AssetHolding.ZERO,
                actorUserId,
                referenceType,
                referenceId,
                null,
                description
        );
        return assetHoldingTransactionRepository.saveAndFlush(tx);
    }

    @Transactional
    public AssetHoldingTransactionResponse releaseAsset(
            UUID userId,
            UUID assetId,
            BigDecimal rawQuantity,
            String referenceType,
            String referenceId,
            String description
    ) {
        requireNonNullId(userId, "User ID is required");
        requireNonNullId(assetId, "Asset ID is required");
        BigDecimal storageQuantity = AssetHolding.normalizeQuantityForStorage(rawQuantity);

        AssetHolding holding = assetHoldingRepository.findByUserIdAndAssetIdForUpdate(userId, assetId)
                .orElseThrow(() -> new InsufficientFundsException("Insufficient reserved asset holdings to release"));

        return releaseLockedHolding(holding, storageQuantity, userId, referenceType, referenceId, description);
    }

    @Transactional
    public AssetHoldingTransaction releaseReservedForCancel(
            AssetHolding lockedHolding,
            BigDecimal rawQuantity,
            UUID userId,
            String referenceType,
            String referenceId,
            String description
    ) {
        Objects.requireNonNull(lockedHolding, "Locked holding must not be null");
        requireNonNullId(userId, "User ID is required");
        BigDecimal storageQuantity = AssetHolding.normalizeQuantityForStorage(rawQuantity);
        lockedHolding.release(storageQuantity);
        AssetHolding savedHolding = assetHoldingRepository.saveAndFlush(lockedHolding);
        AssetHoldingTransaction tx = AssetHoldingTransaction.record(
                savedHolding,
                AssetHoldingTransactionType.RELEASE,
                storageQuantity,
                storageQuantity,
                storageQuantity.negate(),
                userId,
                referenceType,
                referenceId,
                null,
                description
        );
        return assetHoldingTransactionRepository.saveAndFlush(tx);
    }

    private AssetHoldingTransactionResponse releaseLockedHolding(
            AssetHolding holding,
            BigDecimal storageQuantity,
            UUID userId,
            String referenceType,
            String referenceId,
            String description
    ) {
        BigDecimal prevAvailable = holding.getAvailableQuantity();
        BigDecimal prevReserved = holding.getReservedQuantity();

        holding.release(storageQuantity);
        verifyDelta(holding.getAvailableQuantity().subtract(prevAvailable), storageQuantity);
        verifyDelta(prevReserved.subtract(holding.getReservedQuantity()), storageQuantity);

        AssetHolding savedHolding = assetHoldingRepository.saveAndFlush(holding);
        AssetHoldingTransaction tx = AssetHoldingTransaction.record(
                savedHolding,
                AssetHoldingTransactionType.RELEASE,
                storageQuantity,
                storageQuantity,
                storageQuantity.negate(),
                userId,
                referenceType,
                referenceId,
                null,
                description
        );
        AssetHoldingTransaction savedTx = assetHoldingTransactionRepository.saveAndFlush(tx);
        return AssetHoldingTransactionResponse.from(savedTx, savedHolding.getAsset().getSymbol());
    }

    private AssetHolding lockOrCreateHolding(UUID targetUserId, Asset asset) {
        Optional<AssetHolding> existing =
                assetHoldingRepository.findByUserIdAndAssetIdForUpdate(targetUserId, asset.getId());
        if (existing.isPresent()) {
            return existing.get();
        }

        // Serialize initial holding creation per user row to prevent insert races on uq_holding_user_asset
        User targetUser = userRepository.findByIdForUpdate(targetUserId)
                .orElseThrow(UserNotFoundException::new);

        return assetHoldingRepository.findByUserIdAndAssetIdForUpdate(targetUserId, asset.getId())
                .orElseGet(() -> assetHoldingRepository.saveAndFlush(new AssetHolding(targetUser, asset)));
    }

    private void requireNonNullId(UUID id, String message) {
        if (id == null) {
            throw new IllegalArgumentException(message);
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

    private String normalizeReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Funding reason is required");
        }
        String trimmed = reason.trim();
        if (trimmed.length() < 3 || trimmed.length() > 255) {
            throw new IllegalArgumentException("Funding reason must be between 3 and 255 characters");
        }
        return trimmed;
    }

    private void verifyDelta(BigDecimal actual, BigDecimal expected) {
        if (Objects.requireNonNull(actual).compareTo(Objects.requireNonNull(expected)) != 0) {
            throw new IllegalStateException("Asset holding ledger consistency invariant failed");
        }
    }
}
