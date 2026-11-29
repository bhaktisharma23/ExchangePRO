package com.exchangepro.trade;

import com.exchangepro.account.AccountService;
import com.exchangepro.auth.CurrentUserId;
import com.exchangepro.common.web.PageResponse;
import com.exchangepro.instrument.InstrumentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/trades")
@Tag(name = "Trades")
@SecurityRequirement(name = "bearerAuth")
@Validated
public class TradeController {

    private final TradeService trades;
    private final AccountService accounts;

    public TradeController(TradeService trades, AccountService accounts) {
        this.trades = trades;
        this.accounts = accounts;
    }

    @GetMapping
    @Operation(summary = "The current user's executions, newest first; optionally for one symbol or order")
    public PageResponse<TradeResponse> list(@CurrentUserId UUID userId,
                                            @RequestParam(required = false) String symbol,
                                            @RequestParam(required = false) UUID orderId,
                                            @RequestParam(defaultValue = "0") @Min(0) int page,
                                            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        UUID accountId = accounts.accountIdForUser(userId);
        return PageResponse.of(trades.history(accountId, InstrumentService.normalizeSymbol(symbol), orderId,
                PageRequest.of(page, size)));
    }
}
