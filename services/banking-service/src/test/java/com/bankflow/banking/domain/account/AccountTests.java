package com.bankflow.banking.domain.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bankflow.banking.domain.account.exception.AccountBalanceNotZeroException;
import com.bankflow.banking.domain.account.exception.AccountClosedException;
import com.bankflow.banking.domain.account.exception.AccountHeldFundsException;
import com.bankflow.banking.domain.account.exception.InsufficientFundsException;
import com.bankflow.banking.domain.money.Currency;
import com.bankflow.banking.domain.money.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class AccountTests {

    private static final Instant NOW = Instant.parse("2026-11-23T10:00:00Z");

    private static Account openAccount() {
        return Account.open(
                UUID.randomUUID(), "FR7699999000010000000000000", Currency.EUR, null, NOW);
    }

    @Test
    void unCompteOuvertEstActifAvecUnSoldeNul() {
        var account = openAccount();

        assertThat(account.getStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(account.getBalance().isZero()).isTrue();
        assertThat(account.getClosedAt()).isNull();
        assertThat(account.isClosed()).isFalse();
    }

    @Test
    void clotureUnCompteASoldeNul() {
        var account = openAccount();

        account.close(NOW.plusSeconds(5));

        assertThat(account.isClosed()).isTrue();
        assertThat(account.getClosedAt()).isEqualTo(NOW.plusSeconds(5));
    }

    @Test
    void refuseLaClotureSiLeSoldeNEstPasNul() {
        var account = openAccount();
        ReflectionTestUtils.setField(account, "balance", new BigDecimal("0.0100"));

        assertThatThrownBy(() -> account.close(NOW))
                .isInstanceOf(AccountBalanceNotZeroException.class);
        assertThat(account.isClosed()).isFalse();
    }

    @Test
    void refuseUneSecondeCloture() {
        var account = openAccount();
        account.close(NOW);

        assertThatThrownBy(() -> account.close(NOW.plusSeconds(1)))
                .isInstanceOf(AccountClosedException.class);
        assertThat(account.getClosedAt()).isEqualTo(NOW);
    }

    @Test
    void uneReservationReduitLeSoldeDisponibleMaisPasLeSoldeComptable() {
        var account = openAccount();
        account.credit(new Money(new BigDecimal("100.0000"), Currency.EUR));

        account.hold(new Money(new BigDecimal("60.0000"), Currency.EUR));

        assertThat(account.getHeldAmount().amount()).isEqualByComparingTo("60.0000");
        assertThat(account.getAvailableBalance().amount()).isEqualByComparingTo("40.0000");
        assertThat(account.getBalance().amount()).isEqualByComparingTo("100.0000");
    }

    @Test
    void unDebitAuDelaDuSoldeDisponibleEstRefuse() {
        var account = openAccount();
        account.credit(new Money(new BigDecimal("100.0000"), Currency.EUR));
        account.hold(new Money(new BigDecimal("60.0000"), Currency.EUR));

        assertThatThrownBy(() -> account.debit(new Money(new BigDecimal("40.0100"), Currency.EUR)))
                .isInstanceOf(InsufficientFundsException.class);
        assertThat(account.getBalance().amount()).isEqualByComparingTo("100.0000");
        assertThat(account.getHeldAmount().amount()).isEqualByComparingTo("60.0000");

        account.debit(new Money(new BigDecimal("40.0000"), Currency.EUR));
        assertThat(account.getBalance().amount()).isEqualByComparingTo("60.0000");
    }

    @Test
    void uneReservationDepassantLeSoldeEstRefusee() {
        var account = openAccount();
        account.credit(new Money(new BigDecimal("100.0000"), Currency.EUR));

        assertThatThrownBy(() -> account.hold(new Money(new BigDecimal("100.0100"), Currency.EUR)))
                .isInstanceOf(InsufficientFundsException.class);
        assertThat(account.getHeldAmount().isZero()).isTrue();
    }

    @Test
    void uneReservationSurUnCompteClotureEstRefusee() {
        var account = openAccount();
        account.close(NOW.plusSeconds(5));

        assertThatThrownBy(() -> account.hold(new Money(new BigDecimal("10.0000"), Currency.EUR)))
                .isInstanceOf(AccountClosedException.class);
    }

    @Test
    void laClotureEstRefuseeTantQuUneReservationExiste() {
        var account = openAccount();
        account.credit(new Money(new BigDecimal("100.0000"), Currency.EUR));
        account.hold(new Money(new BigDecimal("40.0000"), Currency.EUR));

        assertThatThrownBy(() -> account.close(NOW.plusSeconds(5)))
                .isInstanceOf(AccountHeldFundsException.class);
        assertThat(account.isClosed()).isFalse();
    }
}
