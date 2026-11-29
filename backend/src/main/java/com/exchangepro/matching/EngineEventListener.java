package com.exchangepro.matching;

import java.util.List;

/**
 * Receives the events of each processed command, in sequence order, on the instrument's engine thread.
 * Implementations must be fast and must not block (Phase 5 persists them, Phase 6 publishes them to Kafka).
 */
public interface EngineEventListener {

    void onEvents(String symbol, List<EngineEvent> events);
}
