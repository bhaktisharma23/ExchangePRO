package com.exchangepro.admin;

import com.exchangepro.account.Account;
import com.exchangepro.account.AccountService;
import com.exchangepro.ledger.LedgerBucket;
import com.exchangepro.ledger.LedgerService;
import com.exchangepro.ledger.LedgerService.LedgerTotals;
import com.exchangepro.portfolio.Position;
import com.exchangepro.portfolio.PositionService;
import com.exchangepro.trading.TradingService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Proves the books add up. Every check is recomputed from independent sources:
 * <ol>
 *   <li>The ledger is balanced: the sum of ALL entries is zero and every ledger transaction sums to zero.</li>
 *   <li>Every account's available and reserved balance equals the sum of its ledger entries.</li>
 *   <li>Every account's reserved cash equals what its open BUY orders still hold.</li>
 *   <li>Every position's reserved shares equal the open quantity of its SELL orders.</li>
 * </ol>
 * Runs in one REPEATABLE READ transaction, so all checks see the same consistent snapshot of the database.
 */
@Service
public class ReconciliationService {

    private final AccountService accounts;
    private final LedgerService ledger;
    private final TradingService trading;
    private final PositionService positions;
    private final Clock clock;

    public ReconciliationService(AccountService accounts, LedgerService ledger, TradingService trading,
                                 PositionService positions, Clock clock) {
        this.accounts = accounts;
        this.ledger = ledger;
        this.trading = trading;
        this.positions = positions;
        this.clock = clock;
    }

    public record Report(boolean consistent, Instant checkedAt, int accountsChecked, int positionsChecked,
                         String ledgerGrandTotal, String totalMoneyIssued, long unbalancedTransactions,
                         List<String> problems) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report reconcile() {
        List<String> problems = new ArrayList<>();
        LedgerTotals totals = ledger.totals();
        if (totals.grandTotal().signum() != 0) {
            problems.add("Ledger grand total is " + totals.grandTotal() + ", expected 0");
        }
        if (totals.unbalancedTransactions() > 0) {
            problems.add(totals.unbalancedTransactions() + " ledger transaction(s) do not balance");
        }

        Map<java.util.UUID, BigDecimal> reservedByOrders = trading.reservedCashByAccount();
        List<Account> all = accounts.allAccounts();
        for (Account a : all) {
            compare(problems, "available balance of account " + a.getId(), a.getAvailableBalance(),
                    totals.balance(a.getId(), LedgerBucket.CASH_AVAILABLE));
            compare(problems, "reserved balance of account " + a.getId(), a.getReservedBalance(),
                    totals.balance(a.getId(), LedgerBucket.CASH_RESERVED));
            compare(problems, "reserved balance vs open BUY orders of account " + a.getId(), a.getReservedBalance(),
                    reservedByOrders.getOrDefault(a.getId(), BigDecimal.ZERO));
        }

        Map<String, Long> reservedShares = trading.reservedSharesByAccountAndSymbol();
        List<Position> allPositions = positions.allPositions();
        for (Position p : allPositions) {
            long expected = reservedShares.getOrDefault(p.getAccountId() + "/" + p.getSymbol(), 0L);
            if (p.getReservedQuantity() != expected) {
                problems.add("Position " + p.getSymbol() + " of account " + p.getAccountId() + " reserves "
                        + p.getReservedQuantity() + " shares but its open SELL orders hold " + expected);
            }
        }

        return new Report(problems.isEmpty(), Instant.now(clock), all.size(), allPositions.size(),
                totals.grandTotal().toPlainString(), totals.systemFunding().negate().toPlainString(),
                totals.unbalancedTransactions(), problems);
    }

    private static void compare(List<String> problems, String what, BigDecimal actual, BigDecimal expected) {
        if (actual.compareTo(expected) != 0) {
            problems.add("Mismatch in " + what + ": stored " + actual + ", expected " + expected);
        }
    }
}
