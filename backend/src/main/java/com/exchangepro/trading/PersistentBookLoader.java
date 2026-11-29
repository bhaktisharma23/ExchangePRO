package com.exchangepro.trading;

import com.exchangepro.matching.BookLoader;
import com.exchangepro.matching.RestingOrder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rebuilds an order book from the database: the open orders of the instrument, in their original time
 * priority, and the engine sequence to continue from. Used at start-up and after a failed transaction.
 */
@Component
class PersistentBookLoader implements BookLoader {

    private final OrderRepository orders;
    private final EngineStateRepository engineStates;

    PersistentBookLoader(OrderRepository orders, EngineStateRepository engineStates) {
        this.orders = orders;
        this.engineStates = engineStates;
    }

    @Override
    @Transactional(readOnly = true)
    public RestoredBook load(String symbol) {
        var open = orders.findBySymbolAndStatusInOrderByEngineSequence(symbol, OrderRepository.OPEN).stream()
                .map(o -> new RestingOrder(o.getId(), o.getAccountId(), o.getSide(), o.getLimitPrice(),
                        o.getQuantity(), o.getFilledQuantity(), o.getFilledNotional(), o.getEngineSequence(),
                        o.getCreatedAt()))
                .toList();
        long lastSequence = engineStates.findById(symbol).map(EngineState::getLastSequence).orElse(0L);
        return new RestoredBook(open, lastSequence);
    }
}
