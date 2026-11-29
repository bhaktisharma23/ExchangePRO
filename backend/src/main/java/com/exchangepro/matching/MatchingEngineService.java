package com.exchangepro.matching;

import com.exchangepro.orderbook.BookSnapshot;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Thread-safe front door to the matching engines: the <b>single-writer per instrument</b> model.
 *
 * <h2>How it works</h2>
 * <pre>
 *   caller threads ──submit()──►  partition = hash(symbol) mod N
 *                                 ┌──────────── partition 0: one thread, FIFO queue ──► engines for A, D, …
 *                                 ├──────────── partition 1: one thread, FIFO queue ──► engines for B, E, …
 *                                 └──────────── partition 2: one thread, FIFO queue ──► engines for C, F, …
 * </pre>
 * <ul>
 *   <li>Every command for an instrument goes to the same partition, whose single thread runs commands strictly
 *       one after another in arrival order. So an order book is only ever touched by one thread: no locks, no
 *       races, deterministic results.</li>
 *   <li>Different partitions run in parallel, so instruments are processed independently.</li>
 *   <li>Each partition has a bounded queue. When it is full, new commands fail fast with
 *       {@link MatchingEngineBusyException} instead of piling up without limit.</li>
 *   <li>Callers get a {@link CompletableFuture} completed by the engine thread.</li>
 * </ul>
 * The set of instruments is fixed at start-up; engines are created once and never shared between partitions.
 */
public class MatchingEngineService implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(MatchingEngineService.class);

    private final Supplier<List<InstrumentRules>> instrumentRules;
    private final MatchingProperties properties;
    private final Clock clock;
    private final Supplier<UUID> tradeIds;
    private final List<EngineEventListener> listeners;
    private final AtomicBoolean running = new AtomicBoolean();

    /** Written once in start() before any command is accepted, then only read: safely published (volatile). */
    private volatile Map<String, MatchingEngine> engines = Map.of();
    private volatile ThreadPoolExecutor[] partitions = new ThreadPoolExecutor[0];

    public MatchingEngineService(Supplier<List<InstrumentRules>> instrumentRules, MatchingProperties properties,
                                 Clock clock, Supplier<UUID> tradeIds, List<EngineEventListener> listeners) {
        this.instrumentRules = instrumentRules;
        this.properties = properties;
        this.clock = clock;
        this.tradeIds = tradeIds;
        this.listeners = List.copyOf(listeners);
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        Map<String, MatchingEngine> created = new LinkedHashMap<>();
        for (InstrumentRules rules : instrumentRules.get()) {
            created.put(rules.symbol(), new MatchingEngine(rules, clock, tradeIds));
        }
        ThreadPoolExecutor[] workers = new ThreadPoolExecutor[properties.partitions()];
        for (int i = 0; i < workers.length; i++) {
            int index = i;
            workers[i] = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(properties.queueCapacity()), r -> {
                        Thread t = new Thread(r, "matching-" + index);
                        t.setDaemon(true);
                        return t;
                    }, new ThreadPoolExecutor.AbortPolicy());
        }
        engines = Collections.unmodifiableMap(created);
        partitions = workers;
        log.info("Matching engine started: {} instruments on {} partition thread(s)", created.size(), workers.length);
    }

    /** Stops accepting commands, lets queued commands finish (up to 10 s), then stops the threads. */
    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        for (ThreadPoolExecutor worker : partitions) {
            worker.shutdown();
        }
        for (ThreadPoolExecutor worker : partitions) {
            try {
                if (!worker.awaitTermination(10, TimeUnit.SECONDS)) {
                    worker.shutdownNow();
                }
            } catch (InterruptedException ex) {
                worker.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    // ------------------------------------------------------------------ commands

    public CompletableFuture<MatchResult> submit(OrderRequest request) {
        MatchingEngine engine = request.symbol() == null ? null : engines.get(request.symbol());
        if (engine == null) {
            return CompletableFuture.completedFuture(unknownInstrument(request));
        }
        return execute(request.symbol(), () -> {
            MatchResult result = engine.submit(request);
            publish(request.symbol(), result.events());
            return result;
        });
    }

    public CompletableFuture<CancelResult> cancel(CancelRequest request) {
        MatchingEngine engine = request.symbol() == null ? null : engines.get(request.symbol());
        if (engine == null) {
            return CompletableFuture.completedFuture(
                    new CancelResult(request.orderId(), false, RejectReason.ORDER_NOT_FOUND, 0, List.of()));
        }
        return execute(request.symbol(), () -> {
            CancelResult result = engine.cancel(request);
            publish(request.symbol(), result.events());
            return result;
        });
    }

    /** Snapshot taken ON the engine thread, so it is consistent (never half-way through a match). */
    public CompletableFuture<BookSnapshot> snapshot(String symbol, int depth) {
        MatchingEngine engine = engines.get(symbol);
        if (engine == null) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Unknown instrument " + symbol));
        }
        return execute(symbol, () -> engine.snapshot(depth));
    }

    public boolean supports(String symbol) {
        return engines.containsKey(symbol);
    }

    /** Which partition (thread) owns a symbol. Stable for the lifetime of the service. */
    int partitionOf(String symbol) {
        return Math.floorMod(symbol.hashCode(), partitions.length);
    }

    private <T> CompletableFuture<T> execute(String symbol, Supplier<T> command) {
        if (!running.get()) {
            return CompletableFuture.failedFuture(new IllegalStateException("Matching engine is not running"));
        }
        try {
            return CompletableFuture.supplyAsync(command, partitions[partitionOf(symbol)]);
        } catch (RejectedExecutionException ex) {
            return CompletableFuture.failedFuture(new MatchingEngineBusyException(symbol));
        }
    }

    private void publish(String symbol, List<EngineEvent> events) {
        if (events.isEmpty()) {
            return;
        }
        for (EngineEventListener listener : listeners) {
            try {
                listener.onEvents(symbol, events);
            } catch (RuntimeException ex) {
                log.error("Engine event listener {} failed for {}", listener.getClass().getSimpleName(), symbol, ex);
            }
        }
    }

    private static MatchResult unknownInstrument(OrderRequest r) {
        return new MatchResult(r.orderId(), OrderStatus.REJECTED, r.quantity(), 0, 0, 0, null,
                RejectReason.UNKNOWN_INSTRUMENT, List.of(), List.of());
    }

    /** Symbols handled by this service (for diagnostics). */
    public List<String> symbols() {
        return new ArrayList<>(engines.keySet());
    }
}
