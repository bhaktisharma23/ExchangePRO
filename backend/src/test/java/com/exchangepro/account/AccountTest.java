package com.exchangepro.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Balance rules of the account entity (the ledger side is covered by the integration tests). */
class AccountTest {

    private static Account funded(String amount) {
        Account account = Account.open(UUID.randomUUID(), AccountKind.USER);
        account.creditAvailable(new BigDecimal(amount));
        return account;
    }

    @Test
    void opensEmptyInInrAndIsFundedByCredits() {
        UUID userId = UUID.randomUUID();
        Account account = Account.open(userId, AccountKind.USER);
        assertThat(account.getUserId()).isEqualTo(userId);
        assertThat(account.getCurrency()).isEqualTo("INR");
        assertThat(account.getKind()).isEqualTo(AccountKind.USER);
        assertThat(account.getTotalBalance()).isEqualByComparingTo("0");

        account.creditAvailable(new BigDecimal("100000"));
        assertThat(account.getAvailableBalance()).isEqualByComparingTo("100000").hasScaleOf(4);
        assertThat(account.getReservedBalance()).isEqualByComparingTo("0");
    }

    @Test
    void reserveMovesMoneyFromAvailableToReservedWithoutChangingTheTotal() {
        Account account = funded("1000");
        account.reserve(new BigDecimal("400.25"));
        assertThat(account.getAvailableBalance()).isEqualByComparingTo("599.75");
        assertThat(account.getReservedBalance()).isEqualByComparingTo("400.25");
        assertThat(account.getTotalBalance()).isEqualByComparingTo("1000");

        account.release(new BigDecimal("100.25"));
        assertThat(account.getAvailableBalance()).isEqualByComparingTo("700");
        assertThat(account.getReservedBalance()).isEqualByComparingTo("300");

        account.consumeReserved(new BigDecimal("300"));
        assertThat(account.getReservedBalance()).isEqualByComparingTo("0");
        assertThat(account.getTotalBalance()).isEqualByComparingTo("700");
    }

    @Test
    void cannotReserveMoreThanIsAvailable() {
        Account account = funded("100");
        account.reserve(new BigDecimal("100"));
        assertThatThrownBy(() -> account.reserve(new BigDecimal("0.01"))).isInstanceOf(IllegalStateException.class);
        assertThat(account.getAvailableBalance()).isEqualByComparingTo("0");
    }

    @Test
    void cannotReleaseOrConsumeMoreThanIsReserved() {
        Account account = funded("100");
        account.reserve(new BigDecimal("10"));
        assertThatThrownBy(() -> account.release(new BigDecimal("10.01"))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> account.consumeReserved(new BigDecimal("11")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(account.getReservedBalance()).isEqualByComparingTo("10");
    }

    @Test
    void rejectsZeroAndNegativeAmounts() {
        Account account = funded("100");
        assertThatThrownBy(() -> account.creditAvailable(BigDecimal.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> account.reserve(new BigDecimal("-1"))).isInstanceOf(IllegalArgumentException.class);
    }
}
