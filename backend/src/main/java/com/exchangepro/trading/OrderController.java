package com.exchangepro.trading;

import com.exchangepro.auth.CurrentUserId;
import com.exchangepro.common.web.PageResponse;
import com.exchangepro.matching.OrderStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The caller's orders. The account always comes from the access token, never from the request. */
@RestController
@RequestMapping("/api/v1/orders")
@Tag(name = "Orders")
@SecurityRequirement(name = "bearerAuth")
@Validated
public class OrderController {

    public static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    public static final String REPLAYED = "Idempotent-Replayed";

    private final TradingService trading;

    public OrderController(TradingService trading) {
        this.trading = trading;
    }

    /**
     * 201 with the order (which may be REJECTED, e.g. INSUFFICIENT_FUNDS: the request was valid but could not
     * be executed). A retry with the same Idempotency-Key returns 200 and the original order.
     */
    @PostMapping
    @Operation(summary = "Place a MARKET or LIMIT order (SIMULATED trading with virtual funds)")
    public ResponseEntity<OrderResponse> place(
            @CurrentUserId UUID userId,
            @Parameter(description = "Unique per order, 8-64 chars; reuse it only to retry the same order")
            @RequestHeader(IDEMPOTENCY_KEY) String idempotencyKey,
            @Valid @RequestBody PlaceOrderRequest request) {
        TradingService.PlaceResult result = trading.placeOrder(userId, idempotencyKey, request);
        if (result.replayed()) {
            return ResponseEntity.ok().header(REPLAYED, "true").body(result.order());
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .location(URI.create("/api/v1/orders/" + result.order().orderId()))
                .header(REPLAYED, "false")
                .body(result.order());
    }

    @DeleteMapping("/{orderId}")
    @Operation(summary = "Cancel an open order; reserved funds or shares are released")
    public OrderResponse cancel(@CurrentUserId UUID userId, @PathVariable UUID orderId) {
        return trading.cancelOrder(userId, orderId);
    }

    @GetMapping("/{orderId}")
    @Operation(summary = "Order status")
    public OrderResponse get(@CurrentUserId UUID userId, @PathVariable UUID orderId) {
        return trading.getOrder(userId, orderId);
    }

    @GetMapping
    @Operation(summary = "Order history, newest first; optionally filtered by symbol and status")
    public PageResponse<OrderResponse> list(@CurrentUserId UUID userId,
                                            @RequestParam(required = false) String symbol,
                                            @RequestParam(required = false) List<OrderStatus> status,
                                            @RequestParam(defaultValue = "0") @Min(0) int page,
                                            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        var pageable = PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id")));
        return PageResponse.of(trading.listOrders(userId, symbol, status, pageable));
    }
}
