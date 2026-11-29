package com.exchangepro.leaderboard;

import com.exchangepro.account.AccountService;
import com.exchangepro.auth.CurrentUserId;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Leaderboard")
@SecurityRequirement(name = "bearerAuth")
public class LeaderboardController {

    private final LeaderboardService leaderboard;
    private final PerformanceService performance;
    private final AccountService accounts;

    public LeaderboardController(LeaderboardService leaderboard, PerformanceService performance,
                                 AccountService accounts) {
        this.leaderboard = leaderboard;
        this.performance = performance;
        this.accounts = accounts;
    }

    @GetMapping("/api/v1/leaderboard")
    @Operation(summary = "Top traders by % return on virtual capital (display name, rank, return, trades only)")
    public LeaderboardService.LeaderboardResponse leaderboard(@CurrentUserId UUID userId) {
        return leaderboard.leaderboard(accounts.findAccountIdForUser(userId).orElse(null));
    }

    @GetMapping("/api/v1/portfolio/performance")
    @Operation(summary = "The current user's own trading statistics")
    public PerformanceService.Performance performance(@CurrentUserId UUID userId) {
        return performance.forUser(userId, accounts.accountIdForUser(userId));
    }
}
