package com.exchangepro.matching;

import com.exchangepro.instrument.InstrumentService;
import java.time.Clock;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the engine to the instrument master data and, when present, to the persisted order books (the trading
 * module's {@link BookLoader}). The engine itself has no Spring or database dependency.
 */
@Configuration
class MatchingConfig {

    @Bean
    MatchingEngineService matchingEngineService(InstrumentService instrumentService, MatchingProperties properties,
                                                Clock clock, ObjectProvider<EngineEventListener> listeners,
                                                ObjectProvider<BookLoader> bookLoader) {
        return new MatchingEngineService(
                () -> instrumentService.activeDefinitions().stream()
                        .map(def -> InstrumentRules.from(def, properties.maxOrderQuantity(), properties.maxPrice()))
                        .toList(),
                properties, clock, UUID::randomUUID, listeners.orderedStream().toList(), // zero listeners is fine
                bookLoader.getIfAvailable(() -> BookLoader.EMPTY));
    }
}
