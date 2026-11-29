package com.exchangepro.notification;

import com.exchangepro.account.AccountService;
import com.exchangepro.auth.CurrentUserId;
import com.exchangepro.common.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The current user's notifications (created asynchronously from Kafka order events). */
@RestController
@RequestMapping("/api/v1/notifications")
@Tag(name = "Notifications")
@SecurityRequirement(name = "bearerAuth")
@Validated
public class NotificationController {

    private final NotificationService notifications;
    private final AccountService accounts;

    public NotificationController(NotificationService notifications, AccountService accounts) {
        this.notifications = notifications;
        this.accounts = accounts;
    }

    @GetMapping
    @Operation(summary = "Notifications, newest first")
    public PageResponse<NotificationResponse> list(@CurrentUserId UUID userId,
                                                   @RequestParam(defaultValue = "false") boolean unreadOnly,
                                                   @RequestParam(defaultValue = "0") @Min(0) int page,
                                                   @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.of(notifications.list(accounts.accountIdForUser(userId), unreadOnly,
                PageRequest.of(page, size)));
    }

    @GetMapping("/unread-count")
    @Operation(summary = "Number of unread notifications")
    public Map<String, Long> unreadCount(@CurrentUserId UUID userId) {
        return Map.of("unread", notifications.unreadCount(accounts.accountIdForUser(userId)));
    }

    @PostMapping("/{id}/read")
    @Operation(summary = "Mark a notification as read")
    public NotificationResponse markRead(@CurrentUserId UUID userId, @PathVariable UUID id) {
        return notifications.markRead(accounts.accountIdForUser(userId), id);
    }
}
