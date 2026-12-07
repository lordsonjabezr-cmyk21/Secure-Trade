package com.securetrade.holding.service;

import com.securetrade.asset.domain.Asset;
import com.securetrade.asset.domain.AssetType;
import com.securetrade.asset.repository.AssetRepository;
import com.securetrade.common.exception.DuplicateTransactionException;
import com.securetrade.common.exception.InsufficientFundsException;
import com.securetrade.holding.api.dto.AssetHoldingOperationResponse;
import com.securetrade.holding.domain.AssetHolding;
import com.securetrade.holding.domain.AssetHoldingTransaction;
import com.securetrade.holding.domain.AssetHoldingTransactionType;
import com.securetrade.holding.repository.AssetHoldingRepository;
import com.securetrade.holding.repository.AssetHoldingTransactionRepository;
import com.securetrade.identity.domain.User;
import com.securetrade.identity.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AssetHoldingServiceTests {

    private static final UUID ADMIN_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID USER_ID = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private static final UUID ASSET_ID = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    private static final UUID HOLDING_ID = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");

    private AssetHoldingRepository holdingRepository;
    private AssetHoldingTransactionRepository txRepository;
    private AssetRepository assetRepository;
    private UserRepository userRepository;
    private AssetHoldingService service;
    private User user;
    private Asset asset;

    @BeforeEach
    void setUp() {
        holdingRepository = mock(AssetHoldingRepository.class);
        txRepository = mock(AssetHoldingTransactionRepository.class);
        assetRepository = mock(AssetRepository.class);
        userRepository = mock(UserRepository.class);
        service = new AssetHoldingService(holdingRepository, txRepository, assetRepository, userRepository);

        user = new User("trader@example.com", "hash", "Trader");
        ReflectionTestUtils.setField(user, "id", USER_ID);

        asset = new Asset("AAPL", "Apple Inc.", AssetType.EQUITY, "USD", 4, 2, 4, new BigDecimal("185.00"), true);
        ReflectionTestUtils.setField(asset, "id", ASSET_ID);
    }

    private AssetHolding createHolding() {
        AssetHolding holding = new AssetHolding(user, asset);
        ReflectionTestUtils.setField(holding, "id", HOLDING_ID);
        ReflectionTestUtils.setField(holding, "createdAt", OffsetDateTime.now());
        ReflectionTestUtils.setField(holding, "updatedAt", OffsetDateTime.now());
        return holding;
    }

    @Test
    @DisplayName("adminCreditHolding creates holding, records CREDIT ledger with admin actor, and supports idempotent replay")
    void adminCreditAndIdempotencyWork() {
        AssetHolding holding = createHolding();
        when(assetRepository.findBySymbolIgnoreCase("AAPL")).thenReturn(Optional.of(asset));
        when(holdingRepository.findByUserIdAndAssetIdForUpdate(USER_ID, ASSET_ID))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(holding));
        when(userRepository.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user));
        when(holdingRepository.saveAndFlush(any(AssetHolding.class))).thenReturn(holding);
        when(txRepository.findByHoldingIdAndIdempotencyKey(HOLDING_ID, "adm-1"))
                .thenReturn(Optional.empty());
        when(txRepository.saveAndFlush(any(AssetHoldingTransaction.class)))
                .thenAnswer(inv -> {
                    AssetHoldingTransaction tx = inv.getArgument(0);
                    ReflectionTestUtils.setField(tx, "id", UUID.randomUUID());
                    ReflectionTestUtils.setField(tx, "createdAt", OffsetDateTime.now());
                    return tx;
                });

        AssetHoldingOperationResponse res = service.adminCreditHolding(
                ADMIN_ID, USER_ID, "aapl", new BigDecimal("10.5000"), "Initial grant", "adm-1"
        );

        assertFalse(res.idempotentReplay());
        assertEquals(0, new BigDecimal("10.50000000").compareTo(res.holding().availableQuantity()));
        assertEquals(ADMIN_ID, res.transaction().performedByUserId());
        assertEquals(AssetHoldingTransactionType.CREDIT, res.transaction().transactionType());

        AssetHoldingTransaction existingTx = AssetHoldingTransaction.record(
                holding, AssetHoldingTransactionType.CREDIT, new BigDecimal("10.50000000"),
                new BigDecimal("10.50000000"), AssetHolding.ZERO, ADMIN_ID,
                "ADMIN_CREDIT", ADMIN_ID.toString(), "adm-1", "Initial grant"
        );
        ReflectionTestUtils.setField(existingTx, "id", UUID.randomUUID());

        when(holdingRepository.findByUserIdAndAssetIdForUpdate(USER_ID, ASSET_ID)).thenReturn(Optional.of(holding));
        when(txRepository.findByHoldingIdAndIdempotencyKey(HOLDING_ID, "adm-1"))
                .thenReturn(Optional.of(existingTx));

        AssetHoldingOperationResponse replay = service.adminCreditHolding(
                ADMIN_ID, USER_ID, "AAPL", new BigDecimal("10.5"), "Initial grant", "adm-1"
        );
        assertTrue(replay.idempotentReplay());

        assertThrows(DuplicateTransactionException.class, () ->
                service.adminCreditHolding(ADMIN_ID, USER_ID, "AAPL", new BigDecimal("11.0"), "Different", "adm-1"));
    }

    @Test
    @DisplayName("reserveAsset throws InsufficientFundsException when holding row is absent")
    void reserveWithoutHoldingThrowsInsufficientFunds() {
        when(holdingRepository.findByUserIdAndAssetIdForUpdate(USER_ID, ASSET_ID)).thenReturn(Optional.empty());

        assertThrows(InsufficientFundsException.class, () ->
                service.reserveAsset(USER_ID, ASSET_ID, new BigDecimal("1.0"), "ORDER", "ord-1", "Sell"));
    }
}
