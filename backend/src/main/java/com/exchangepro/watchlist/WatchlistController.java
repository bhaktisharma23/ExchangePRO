package com.exchangepro.watchlist;

import com.exchangepro.auth.CurrentUserId;
import com.exchangepro.watchlist.WatchlistService.WatchlistItem;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The current user's watchlist. PUT adds (idempotent), DELETE removes; both return the updated list. */
@RestController
@RequestMapping("/api/v1/watchlist")
@Tag(name = "Watchlist")
@SecurityRequirement(name = "bearerAuth")
public class WatchlistController {

    private final WatchlistService watchlist;

    public WatchlistController(WatchlistService watchlist) {
        this.watchlist = watchlist;
    }

    @GetMapping
    @Operation(summary = "Instruments on the current user's watchlist, oldest first")
    public List<WatchlistItem> list(@CurrentUserId UUID userId) {
        return watchlist.list(userId);
    }

    @PutMapping("/{symbol}")
    @Operation(summary = "Add an instrument (no-op if already present)")
    public List<WatchlistItem> add(@CurrentUserId UUID userId, @PathVariable String symbol) {
        return watchlist.add(userId, symbol);
    }

    @DeleteMapping("/{symbol}")
    @Operation(summary = "Remove an instrument (no-op if absent)")
    public List<WatchlistItem> remove(@CurrentUserId UUID userId, @PathVariable String symbol) {
        return watchlist.remove(userId, symbol);
    }
}
