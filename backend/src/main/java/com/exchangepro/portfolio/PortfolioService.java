package com.exchangepro.portfolio;

import com.exchangepro.account.AccountResponse;
import com.exchangepro.account.AccountService;
import com.exchangepro.common.money.Money;
import com.exchangepro.marketdata.LiveMarketState;
import com.exchangepro.marketdata.MarketDataService;
import com.exchangepro.portfolio.PortfolioResponse.Holding;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Values a user's holdings at the latest market price. Read-only. */
@Service
public class PortfolioService {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final AccountService accounts;
    private final PositionService positions;
    private final LiveMarketState market;
    private final MarketDataService marketData;

    public PortfolioService(AccountService accounts, PositionService positions, LiveMarketState market,
                            MarketDataService marketData) {
        this.accounts = accounts;
        this.positions = positions;
        this.market = market;
        this.marketData = marketData;
    }

    @Transactional(readOnly = true)
    public PortfolioResponse portfolio(UUID userId) {
        AccountResponse account = accounts.getAccountForUser(userId);
        List<Holding> holdings = new ArrayList<>();
        BigDecimal invested = Money.zero();
        BigDecimal marketValue = Money.zero();
        BigDecimal realized = Money.zero();
        boolean allPriced = true;

        for (Position p : positions.positionsOf(account.accountId())) {
            realized = realized.add(p.getRealizedPnl());
            if (p.getQuantity() == 0) {
                continue; // closed position: only its realized P&L still counts
            }
            BigDecimal last = market.get(p.getSymbol()).map(s -> s.quote().lastPrice()).orElse(null);
            invested = invested.add(p.getCostBasis());
            BigDecimal value = null;
            BigDecimal unrealized = null;
            BigDecimal unrealizedPct = null;
            if (last != null) {
                value = Money.normalize(last.multiply(BigDecimal.valueOf(p.getQuantity())));
                unrealized = Money.normalize(value.subtract(p.getCostBasis()));
                unrealizedPct = p.getCostBasis().signum() == 0 ? null
                        : unrealized.multiply(HUNDRED).divide(p.getCostBasis(), 2, Money.ROUNDING);
                marketValue = marketValue.add(value);
            } else {
                allPriced = false;
            }
            holdings.add(new Holding(p.getSymbol(), p.getQuantity(), p.getReservedQuantity(), p.availableQuantity(),
                    p.averagePrice(), p.getCostBasis(), last == null ? null : Money.normalize(last), value,
                    unrealized, unrealizedPct, p.getRealizedPnl()));
        }

        BigDecimal cash = account.availableBalance().add(account.reservedBalance());
        return new PortfolioResponse(account.currency(), account.availableBalance(), account.reservedBalance(),
                Money.normalize(invested),
                allPriced ? Money.normalize(marketValue) : null,
                allPriced ? Money.normalize(marketValue.subtract(invested)) : null,
                Money.normalize(realized),
                allPriced ? Money.normalize(cash.add(marketValue)) : null,
                marketData.source(), market.asOf(), holdings);
    }
}
