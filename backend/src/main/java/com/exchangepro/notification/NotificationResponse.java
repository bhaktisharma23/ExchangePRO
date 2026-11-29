package com.exchangepro.notification;

import java.time.Instant;
import java.util.UUID;

public record NotificationResponse(UUID id, Notification.Type type, String title, String message, UUID orderId,
                                   String symbol, Instant createdAt, boolean read) {

    static NotificationResponse from(Notification n) {
        return new NotificationResponse(n.getId(), n.getType(), n.getTitle(), n.getMessage(), n.getOrderId(),
                n.getSymbol(), n.getCreatedAt(), n.getReadAt() != null);
    }
}
