package com.securetrade.wallet.domain;

import com.securetrade.common.exception.InsufficientFundsException;
import com.securetrade.common.exception.InvalidAmountException;
import com.securetrade.common.util.MoneyUtils;
import com.securetrade.identity.domain.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class WalletTests {

    private Wallet createWallet() {
        User user = new User("trader@example.com", "hash", "Trader User");
        return new Wallet(user, "USD");
    }

    @Test
    @DisplayName("New wallet initializes zero available, reserved, and total balances")
    void newWalletStartsAtZero() {
        Wallet wallet = createWallet();

        assertEquals("USD", wallet.getCurrency());
        assertEquals(MoneyUtils.ZERO, wallet.getAvailableBalance());
        assertEquals(MoneyUtils.ZERO, wallet.getReservedBalance());
        assertEquals(MoneyUtils.ZERO, wallet.getTotalBalance());
    }

    @Test
    @DisplayName("Deposit, reserve, release, and withdrawal preserve balance invariants")
    void balanceTransitionsPreserveInvariants() {
        Wallet wallet = createWallet();

        wallet.deposit(new BigDecimal("500.25"));
        assertEquals(new BigDecimal("500.2500"), wallet.getAvailableBalance());
        assertEquals(new BigDecimal("0.0000"), wallet.getReservedBalance());
        assertEquals(new BigDecimal("500.2500"), wallet.getTotalBalance());

        wallet.reserve(new BigDecimal("200.00"));
        assertEquals(new BigDecimal("300.2500"), wallet.getAvailableBalance());
        assertEquals(new BigDecimal("200.0000"), wallet.getReservedBalance());
        assertEquals(new BigDecimal("500.2500"), wallet.getTotalBalance());

        // Cannot withdraw funds that are reserved (total is 500.25, available is 300.25)
        assertThrows(InsufficientFundsException.class, () -> wallet.withdraw(new BigDecimal("350.00")));
        assertEquals(new BigDecimal("300.2500"), wallet.getAvailableBalance());

        wallet.release(new BigDecimal("50.00"));
        assertEquals(new BigDecimal("350.2500"), wallet.getAvailableBalance());
        assertEquals(new BigDecimal("150.0000"), wallet.getReservedBalance());
        assertEquals(new BigDecimal("500.2500"), wallet.getTotalBalance());

        wallet.withdraw(new BigDecimal("350.25"));
        assertEquals(new BigDecimal("0.0000"), wallet.getAvailableBalance());
        assertEquals(new BigDecimal("150.0000"), wallet.getReservedBalance());
        assertEquals(new BigDecimal("150.0000"), wallet.getTotalBalance());

        wallet.debitReserved(new BigDecimal("150.00"));
        assertEquals(MoneyUtils.ZERO, wallet.getAvailableBalance());
        assertEquals(MoneyUtils.ZERO, wallet.getReservedBalance());
        assertEquals(MoneyUtils.ZERO, wallet.getTotalBalance());
    }

    @Test
    @DisplayName("Wallet rejects releasing or debiting more than reserved balance")
    void rejectsOverReleaseOrOverDebit() {
        Wallet wallet = createWallet();
        wallet.deposit(new BigDecimal("100.00"));
        wallet.reserve(new BigDecimal("40.00"));

        assertThrows(InsufficientFundsException.class, () -> wallet.release(new BigDecimal("40.0001")));
        assertThrows(InsufficientFundsException.class, () -> wallet.debitReserved(new BigDecimal("50.00")));
    }

    @Test
    @DisplayName("Wallet rejects invalid amounts across all operations")
    void rejectsInvalidAmounts() {
        Wallet wallet = createWallet();

        assertThrows(InvalidAmountException.class, () -> wallet.deposit(BigDecimal.ZERO));
        assertThrows(InvalidAmountException.class, () -> wallet.deposit(new BigDecimal("-10")));
        assertThrows(InvalidAmountException.class, () -> wallet.withdraw(new BigDecimal("1.12345")));
        assertThrows(InvalidAmountException.class, () -> wallet.reserve(null));
        assertThrows(InvalidAmountException.class, () -> wallet.release(new BigDecimal("-1")));
    }
}
