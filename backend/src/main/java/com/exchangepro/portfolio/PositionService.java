package com.exchangepro.portfolio;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Changes share positions. Always inside the caller's transaction.
 *
 * <p>Positions of an instrument are only changed by that instrument's matching-engine thread (all orders,
 * cancels and settlements for a symbol run there), so they are never written concurrently. Optimistic locking
 * ({@code version}) would still detect it if that ever changed.
 */
@Service
public class PositionService {

    private final PositionRepository repository;

    public PositionService(PositionRepository repository) {
        this.repository = repository;
    }

    /**
     * Reserves shares for a new SELL order.
     *
     * @return false if the account does not hold enough unreserved shares (the order must be rejected)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryReserve(UUID accountId, String symbol, long quantity) {
        Position position = repository.findByAccountIdAndSymbol(accountId, symbol).orElse(null);
        if (position == null || position.availableQuantity() < quantity) {
            return false;
        }
        position.reserve(quantity);
        return true;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void release(UUID accountId, String symbol, long quantity) {
        if (quantity > 0) {
            load(accountId, symbol).release(quantity);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void applyBuy(UUID accountId, String symbol, long quantity, BigDecimal price) {
        Position position = repository.findByAccountIdAndSymbol(accountId, symbol)
                .orElseGet(() -> repository.save(Position.empty(accountId, symbol)));
        position.buy(quantity, price);
    }

    /** @return realized profit/loss of the sale */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal applySell(UUID accountId, String symbol, long quantity, BigDecimal price) {
        return load(accountId, symbol).sellReserved(quantity, price);
    }

    /**
     * Creates shares out of nothing. ONLY for the simulated market maker's initial inventory; there is no API
     * for it. Audited by the caller.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void issueShares(UUID accountId, String symbol, long quantity, BigDecimal costPrice) {
        applyBuy(accountId, symbol, quantity, costPrice);
    }

    @Transactional(readOnly = true)
    public List<Position> positionsOf(UUID accountId) {
        return repository.findByAccountIdOrderBySymbol(accountId);
    }

    @Transactional(readOnly = true)
    public long availableQuantity(UUID accountId, String symbol) {
        return repository.findByAccountIdAndSymbol(accountId, symbol).map(Position::availableQuantity).orElse(0L);
    }

    @Transactional(readOnly = true)
    public List<Position> allPositions() {
        return repository.findAllByOrderByAccountIdAscSymbolAsc();
    }

    private Position load(UUID accountId, String symbol) {
        return repository.findByAccountIdAndSymbol(accountId, symbol)
                .orElseThrow(() -> new IllegalStateException("No position in " + symbol + " for " + accountId));
    }
}
