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
 * The set of instruments is fixed at start-up and never shared between partitions.
 *
 * <h2>Recovery (Phase 5)</h2>
 * The in-memory book is a fast copy of the orders the database says are open. At start-up every book is loaded
 * from the {@link BookLoader}. If a task given to {@link #run} throws (for example because its database
 * transaction rolled back), the instrument's engine is thrown away and rebuilt from the loader, so uncommitted
 * in-memory changes disappear together with the rolled-back transaction. If even the rebuild fails, the
 * instrument is HALTED and refuses further commands until restart, rather than trading on a book that might be
 * wrong.
 */
public class MatchingEngineService implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(MatchingEngineService.class);

    private final Supplier<List<InstrumentRules>> instrumentRules;
    private final MatchingProperties properties;
    private final Clock clock;
    private final Supplier<UUID> tradeIds;
    private final List<EngineEventListener> listeners;
    private final BookLoader bookLoader;
    private final AtomicBoolean running = new AtomicBoolean();

    /** Written once in start() before any command is accepted, then only read: safely published (volatile). */
    private volatile Map<String, Slot> slots = Map.of();
    private volatile ThreadPoolExecutor[] partitions = new ThreadPoolExecutor[0];

    /**
     * Holds an instrument's engine. The map of slots never changes after start(), but the engine inside a slot
     * can be replaced during recovery. The mutable fields are read and written ONLY on the instrument's
     * partition thread (inside tasks), so they need no synchronisation.
     */
    private static final class Slot {
        final InstrumentRules rules;
        MatchingEngine engine;
        boolean halted;

        Slot(InstrumentRules rules) {
            this.rules = rules;
        }
    }

    /** Work executed on an instrument's engine thread with exclusive access to its engine. */
    @FunctionalInterface
    public interface EngineTask<T> {
        /** The engine reference must not escape this method: it is only safe on the engine thread. */
        T run(MatchingEngine engine);
    }

    public MatchingEngineService(Supplier<List<InstrumentRules>> instrumentRules, MatchingProperties properties,
                                 Clock clock, Supplier<UUID> tradeIds, List<EngineEventListener> listeners) {
        this(instrumentRules, properties, clock, tradeIds, listeners, BookLoader.EMPTY);
    }

    public MatchingEngineService(Supplier<List<InstrumentRules>> instrumentRules, MatchingProperties properties,
                                 Clock clock, Supplier<UUID> tradeIds, List<EngineEventListener> listeners,
                                 BookLoader bookLoader) {
        this.instrumentRules = instrumentRules;
        this.properties = properties;
        this.clock = clock;
        this.tradeIds = tradeIds;
        this.listeners = List.copyOf(listeners);
        this.bookLoader = bookLoader;
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        Map<String, Slot> created = new LinkedHashMap<>();
        int restoredOrders = 0;
        for (InstrumentRules rules : instrumentRules.get()) {
            Slot slot = new Slot(rules);
            slot.engine = loadEngine(rules);
            restoredOrders += slot.engine.openOrderCount();
            created.put(rules.symbol(), slot);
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
        slots = Collections.unmodifiableMap(created);
        partitions = workers;
        log.info("Matching engine started: {} instruments on {} partition thread(s), {} open order(s) restored",
                created.size(), workers.length, restoredOrders);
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
        if (!supports(request.symbol())) {
            return CompletableFuture.completedFuture(unknownInstrument(request));
        }
        return run(request.symbol(), engine -> {
            MatchResult result = engine.submit(request);
            publish(request.symbol(), result.events());
            return result;
        });
    }

    public CompletableFuture<CancelResult> cancel(CancelRequest request) {
        if (!supports(request.symbol())) {
            return CompletableFuture.completedFuture(
                    new CancelResult(request.orderId(), false, RejectReason.ORDER_NOT_FOUND, 0, List.of()));
        }
        return run(request.symbol(), engine -> {
            CancelResult result = engine.cancel(request);
            publish(request.symbol(), result.events());
            return result;
        });
    }

    /** Snapshot taken ON the engine thread, so it is consistent (never half-way through a match). */
    public CompletableFuture<BookSnapshot> snapshot(String symbol, int depth) {
        return run(symbol, engine -> engine.snapshot(depth));
    }

    /**
     * Runs {@code task} on the instrument's engine thread with exclusive access to its engine. This is how the
     * trading layer combines matching and its database transaction into one step.
     *
     * <p>If the task throws, the engine is rebuilt from the {@link BookLoader} before the next command runs, and
     * the returned future fails with the task's exception.
     */
    public <T> CompletableFuture<T> run(String symbol, EngineTask<T> task) {
        Slot slot = symbol == null ? null : slots.get(symbol);
        if (slot == null) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Unknown instrument " + symbol));
        }
        return execute(symbol, () -> {
            if (slot.halted) {
                throw new InstrumentHaltedException(symbol);
            }
            try {
                return task.run(slot.engine);
            } catch (RuntimeException ex) {
                recover(slot, ex);
                throw ex;
            }
        });
    }

    public boolean supports(String symbol) {
        return symbol != null && slots.containsKey(symbol);
    }

    /** Trading rules of an instrument, or null if it is not traded. Immutable, safe from any thread. */
    public InstrumentRules rules(String symbol) {
        Slot slot = symbol == null ? null : slots.get(symbol);
        return slot == null ? null : slot.rules;
    }

    /** Which partition (thread) owns a symbol. Stable for the lifetime of the service. */
    int partitionOf(String symbol) {
        return Math.floorMod(symbol.hashCode(), partitions.length);
    }

    private MatchingEngine loadEngine(InstrumentRules rules) {
        MatchingEngine engine = new MatchingEngine(rules, clock, tradeIds);
        BookLoader.RestoredBook book = bookLoader.load(rules.symbol());
        engine.restore(book.orders(), book.lastSequence());
        return engine;
    }

    /** Runs on the partition thread after a failed task: replace the engine with one rebuilt from storage. */
    private void recover(Slot slot, RuntimeException cause) {
        String symbol = slot.rules.symbol();
        log.warn("Command for {} failed ({}); rebuilding its order book from the database", symbol,
                cause.getClass().getSimpleName());
        try {
            slot.engine = loadEngine(slot.rules);
        } catch (RuntimeException rebuildFailure) {
            slot.halted = true;
            log.error("Could not rebuild the order book for {}; instrument HALTED until restart", symbol,
                    rebuildFailure);
        }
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
        return new ArrayList<>(slots.keySet());
    }
}
