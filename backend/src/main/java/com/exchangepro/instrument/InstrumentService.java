package com.exchangepro.instrument;

import com.exchangepro.common.error.ResourceNotFoundException;
import java.util.List;
import java.util.Locale;
import com.exchangepro.infrastructure.redis.CacheConfig;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InstrumentService {

    private final InstrumentRepository repository;
    /** This bean through its proxy, so internal calls still use the cache. */
    private final org.springframework.beans.factory.ObjectProvider<InstrumentService> proxied;

    public InstrumentService(InstrumentRepository repository,
                             org.springframework.beans.factory.ObjectProvider<InstrumentService> proxied) {
        this.repository = repository;
        this.proxied = proxied;
    }

    private InstrumentService self() {
        InstrumentService p = proxied.getIfAvailable();
        return p != null ? p : this;
    }

    /** Symbols are stored upper-case; user input is normalised the same way. */
    public static String normalizeSymbol(String symbol) {
        return symbol == null ? null : symbol.trim().toUpperCase(Locale.ROOT);
    }

    @Transactional(readOnly = true)
    public Page<InstrumentResponse> search(String query, String sector, Pageable pageable) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        String escaped = escapeLike(q);
        String sectorFilter = sector == null || sector.isBlank() ? null : sector.trim();
        return repository.search("%" + escaped + "%", escaped + "%", q, sectorFilter, pageable)
                .map(InstrumentResponse::from);
    }

    @Cacheable(cacheNames = CacheConfig.INSTRUMENT, key = "T(com.exchangepro.instrument.InstrumentService).normalizeSymbol(#symbol)")
    @Transactional(readOnly = true)
    public InstrumentResponse getBySymbol(String symbol) {
        return InstrumentResponse.from(load(symbol));
    }

    /** Internal: instrument with simulator parameters. Throws 404 for unknown/inactive symbols. */
    @Transactional(readOnly = true)
    public InstrumentDefinition getDefinition(String symbol) {
        return InstrumentDefinition.from(load(symbol));
    }

    @Cacheable(CacheConfig.SECTORS)
    /** Admin: every instrument including inactive ones, with its trading state. */
    @Transactional(readOnly = true)
    public List<InstrumentResponse> allInstruments() {
        return repository.findAll(org.springframework.data.domain.Sort.by("symbol")).stream()
                .map(InstrumentResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<String> sectors() {
        return repository.findActiveSectors();
    }

    /** Active instruments with simulator parameters, for the market-data module. */
    @Transactional(readOnly = true)
    public List<InstrumentDefinition> activeDefinitions() {
        return repository.findByActiveTrueOrderBySymbol().stream().map(InstrumentDefinition::from).toList();
    }

    @Cacheable(CacheConfig.ACTIVE_INSTRUMENTS)
    /** Admin: halt or resume trading. Evicts the cached copies so every instance sees the change at once. */
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheConfig.INSTRUMENT, key = "T(com.exchangepro.instrument.InstrumentService).normalizeSymbol(#symbol)"),
            @CacheEvict(cacheNames = CacheConfig.ACTIVE_INSTRUMENTS, allEntries = true)})
    @Transactional
    public InstrumentResponse setTradingEnabled(String symbol, boolean enabled) {
        Instrument instrument = load(symbol);
        instrument.setTradingEnabled(enabled);
        repository.flush();
        return InstrumentResponse.from(instrument);
    }

    /** True if new orders may be placed. Reads the cached copy (evicted on change). */
    public boolean isTradingEnabled(String symbol) {
        return self().getBySymbol(symbol).tradingEnabled();
    }

    @Transactional(readOnly = true)
    public List<InstrumentResponse> activeInstruments() {
        return repository.findByActiveTrueOrderBySymbol().stream().map(InstrumentResponse::from).toList();
    }

    private Instrument load(String symbol) {
        String normalized = normalizeSymbol(symbol);
        return repository.findBySymbol(normalized)
                .filter(Instrument::isActive)
                .orElseThrow(() -> new ResourceNotFoundException("Instrument", normalized));
    }

    /**
     * Escapes LIKE wildcards so user input is matched literally: searching for "50%" must not mean
     * "anything starting with 50". (The query itself is parameterised, so this is about correctness, not
     * SQL injection.)
     */
    static String escapeLike(String input) {
        return input.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
