package com.exchangepro.admin;

import com.exchangepro.auth.CurrentUserId;
import com.exchangepro.common.web.PageResponse;
import com.exchangepro.instrument.InstrumentResponse;
import com.exchangepro.instrument.InstrumentService;
import com.exchangepro.user.UserProfileResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Admin dashboard API: user and instrument management, order/trade monitoring, system overview. */
@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "Admin")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasRole('ADMIN')")
@Validated
public class AdminOperationsController {

    private final AdminService admin;
    private final AdminMonitoringService monitoring;
    private final InstrumentService instruments;

    public AdminOperationsController(AdminService admin, AdminMonitoringService monitoring,
                                     InstrumentService instruments) {
        this.admin = admin;
        this.monitoring = monitoring;
        this.instruments = instruments;
    }

    public record EnabledChange(@NotNull Boolean enabled) {}

    public record TradingChange(@NotNull Boolean tradingEnabled) {}

    @PatchMapping("/users/{userId}")
    @Operation(summary = "Enable or disable a user (disabling signs them out everywhere immediately)")
    public UserProfileResponse setUserEnabled(@CurrentUserId UUID adminId, @PathVariable UUID userId,
                                              @Valid @RequestBody EnabledChange change) {
        return admin.setUserEnabled(adminId, userId, change.enabled());
    }

    @GetMapping("/instruments")
    @Operation(summary = "All instruments with their trading state")
    public List<InstrumentResponse> instruments() {
        return instruments.allInstruments();
    }

    @PatchMapping("/instruments/{symbol}")
    @Operation(summary = "Halt or resume trading in an instrument (new orders refused while halted)")
    public InstrumentResponse setTrading(@CurrentUserId UUID adminId, @PathVariable String symbol,
                                         @Valid @RequestBody TradingChange change) {
        return admin.setTradingEnabled(adminId, symbol, change.tradingEnabled());
    }

    @GetMapping("/orders")
    @Operation(summary = "Orders of all users, newest first")
    public PageResponse<AdminMonitoringService.AdminOrder> orders(
            @RequestParam(required = false) String symbol, @RequestParam(required = false) String status,
            @RequestParam(required = false) String trader,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(200) int size) {
        return monitoring.orders(symbol, status, trader, page, size);
    }

    @GetMapping("/trades")
    @Operation(summary = "All trades, newest first, with buyer and seller")
    public PageResponse<AdminMonitoringService.AdminTrade> trades(
            @RequestParam(required = false) String symbol,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(200) int size) {
        return monitoring.trades(symbol, page, size);
    }

    @GetMapping("/system")
    @Operation(summary = "Health of every component, trading engine state, activity today, runtime")
    public AdminMonitoringService.SystemOverview system() {
        return monitoring.overview();
    }
}
