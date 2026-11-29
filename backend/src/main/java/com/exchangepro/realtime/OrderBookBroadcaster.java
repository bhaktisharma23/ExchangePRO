package com.exchangepro.realtime;

import com.exchangepro.realtime.RealtimeMessages.OrderBookUpdate;
import com.exchangepro.trading.BookChangeListener;
import com.exchangepro.trading.MarketDepthService;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.stereotype.Component;

/**
 * Pushes order-book snapshots to {@code /topic/market/orderbook/{symbol}}.
 *
 * <p><b>Coalescing:</b> a burst of orders (say the market maker re-quoting) marks the book "dirty" many times,
 * but at most one snapshot per instrument is sent per {@code bookPushInterval}, and only if somebody is
 * subscribed. Each snapshot is the full top of the book (not a diff), so a client that missed one simply catches
 * up with the next; it uses the engine {@code sequence} to ignore a stale one.
 *
 * <p>The marking happens on the engine thread (after commit); taking and sending the snapshot happens on this
 * class's own thread, so pushing never slows down matching.
 */
@Component
public class OrderBookBroadcaster implements BookChangeListener, SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(OrderBookBroadcaster.class);
    static final int DEPTH = 10;

    private final Set<String> dirty = ConcurrentHashMap.newKeySet();
    private final MarketDepthService depth;
    private final SimpMessagingTemplate messaging;
    private final SimpUserRegistry users;
    private final RealtimeProperties properties;
    private volatile ScheduledExecutorService scheduler;

    public OrderBookBroadcaster(MarketDepthService depth, SimpMessagingTemplate messaging, SimpUserRegistry users,
                                RealtimeProperties properties) {
        this.depth = depth;
        this.messaging = messaging;
        this.users = users;
        this.properties = properties;
    }

    @Override
    public void bookChanged(String symbol) {
        dirty.add(symbol);
    }

    /** Sends one snapshot for every dirty book that has subscribers. Public for tests. */
    public void flush() {
        List<String> symbols = new ArrayList<>(dirty);
        for (String symbol : symbols) {
            dirty.remove(symbol);
            String destination = RealtimeDestinations.orderBook(symbol);
            if (users.findSubscriptions(s -> destination.equals(s.getDestination())).isEmpty()) {
                continue;
            }
            depth.snapshot(symbol, DEPTH).whenComplete((book, ex) -> {
                if (ex != null) {
                    log.debug("Order book snapshot for {} failed: {}", symbol, ex.getMessage());
                    return;
                }
                messaging.convertAndSend(destination,
                        new OrderBookUpdate("ORDER_BOOK", RealtimeMessages.VERSION, book));
            });
        }
    }

    @Override
    public synchronized void start() {
        if (scheduler != null) {
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "book-push");
            t.setDaemon(true);
            return t;
        });
        long every = properties.bookPushInterval().toMillis();
        scheduler.scheduleWithFixedDelay(() -> {
            try {
                flush();
            } catch (RuntimeException ex) {
                log.warn("Order book push failed: {}", ex.getMessage());
            }
        }, every, every, TimeUnit.MILLISECONDS);
    }

    @Override
    public synchronized void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    @Override
    public boolean isRunning() {
        return scheduler != null;
    }
}
