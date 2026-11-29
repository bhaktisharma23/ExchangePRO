package com.exchangepro.notification;

import com.exchangepro.common.error.ResourceNotFoundException;
import com.exchangepro.events.EventPayloads.OrderEvent;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationService {

    private final NotificationRepository repository;
    private final Clock clock;

    public NotificationService(NotificationRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** Creates the notification for an order event (inside the consumer's transaction). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void create(UUID eventId, Notification.Type type, OrderEvent e) {
        String side = "BUY".equals(e.side()) ? "Buy" : "Sell";
        String what = side + " " + e.quantity() + " " + e.symbol();
        String title;
        String message;
        switch (type) {
            case ORDER_FILLED -> {
                title = "Order filled";
                message = what + " filled at an average price of " + rupees(e.averagePrice()) + ".";
            }
            case ORDER_PARTIALLY_FILLED -> {
                title = "Order partially filled";
                message = what + ": " + e.lastQuantity() + " executed at " + rupees(e.lastPrice()) + " ("
                        + e.filledQuantity() + " of " + e.quantity() + " filled so far).";
            }
            case ORDER_CANCELLED -> {
                title = "Order cancelled";
                message = what + ": " + e.cancelledQuantity() + " cancelled"
                        + ("INSUFFICIENT_LIQUIDITY".equals(e.reason()) ? " (not enough liquidity for a market order)" : "")
                        + (e.filledQuantity() != null && e.filledQuantity() > 0 ? ", " + e.filledQuantity() + " filled" : "")
                        + ".";
            }
            case ORDER_REJECTED -> {
                title = "Order rejected";
                message = what + " was rejected: " + readable(e.reason()) + ".";
            }
            default -> throw new IllegalArgumentException(type.name());
        }
        repository.save(new Notification(e.accountId(), eventId, type, title, message, e.orderId(), e.symbol(),
                Instant.now(clock)));
    }

    @Transactional(readOnly = true)
    public Page<NotificationResponse> list(UUID accountId, boolean unreadOnly, Pageable pageable) {
        Page<Notification> page = unreadOnly
                ? repository.findByAccountIdAndReadAtIsNullOrderByCreatedAtDesc(accountId, pageable)
                : repository.findByAccountIdOrderByCreatedAtDesc(accountId, pageable);
        return page.map(NotificationResponse::from);
    }

    @Transactional(readOnly = true)
    public long unreadCount(UUID accountId) {
        return repository.countByAccountIdAndReadAtIsNull(accountId);
    }

    @Transactional
    public NotificationResponse markRead(UUID accountId, UUID notificationId) {
        Notification n = repository.findByIdAndAccountId(notificationId, accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Notification", notificationId));
        n.markRead(Instant.now(clock));
        return NotificationResponse.from(n);
    }

    private static String rupees(BigDecimal amount) {
        if (amount == null) {
            return "-";
        }
        NumberFormat f = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-IN"));
        f.setMinimumFractionDigits(2);
        f.setMaximumFractionDigits(2);
        return "INR " + f.format(amount);
    }

    private static String readable(String reason) {
        return reason == null ? "unknown reason" : reason.toLowerCase(Locale.ROOT).replace('_', ' ');
    }
}
