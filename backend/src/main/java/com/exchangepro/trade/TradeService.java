package com.exchangepro.trade;

import com.exchangepro.matching.Trade;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TradeService {

    private final TradeRecordRepository repository;

    public TradeService(TradeRecordRepository repository) {
        this.repository = repository;
    }

    /** Stores a settled trade, in the settlement transaction. A duplicate fails on the unique keys. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(Trade trade) {
        repository.save(TradeRecord.from(trade));
    }

    /** Latest executions of a symbol, newest first, without any account information. */
    @Transactional(readOnly = true)
    public java.util.List<PublicTradeResponse> recent(String symbol, int limit) {
        return repository.findBySymbolOrderByEngineSequenceDesc(symbol,
                org.springframework.data.domain.PageRequest.of(0, limit)).stream()
                .map(PublicTradeResponse::from).toList();
    }

    /** The account's executions, newest first, optionally for one symbol or one order. */
    @Transactional(readOnly = true)
    public Page<TradeResponse> history(UUID accountId, String symbol, UUID orderId, Pageable pageable) {
        return repository.fills(accountId, symbol == null ? "" : symbol, orderId == null ? "" : orderId.toString(),
                pageable).map(TradeResponse::from);
    }
}
