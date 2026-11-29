package com.exchangepro.admin;

import com.exchangepro.audit.AuditAction;
import com.exchangepro.audit.AuditService;
import com.exchangepro.auth.RefreshTokenService;
import com.exchangepro.common.error.ErrorCode;
import com.exchangepro.common.error.ExchangeProException;
import com.exchangepro.infrastructure.redis.DisabledUsers;
import com.exchangepro.instrument.InstrumentResponse;
import com.exchangepro.instrument.InstrumentService;
import com.exchangepro.realtime.WebSocketSessionRegistry;
import com.exchangepro.user.UserProfileResponse;
import com.exchangepro.user.UserService;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Administrative actions. Each one is applied and audited in ONE transaction (who did what, when, to whom);
 * side effects outside the database (Redis marker, closing WebSockets) happen only after that commit.
 */
@Service
public class AdminService {

    private static final Logger log = LoggerFactory.getLogger(AdminService.class);

    private final UserService users;
    private final RefreshTokenService refreshTokens;
    private final InstrumentService instruments;
    private final AuditService audit;
    private final DisabledUsers disabledUsers;
    private final WebSocketSessionRegistry webSockets;
    private final TransactionTemplate tx;

    public AdminService(UserService users, RefreshTokenService refreshTokens, InstrumentService instruments,
                        AuditService audit, DisabledUsers disabledUsers, WebSocketSessionRegistry webSockets,
                        PlatformTransactionManager transactionManager) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.instruments = instruments;
        this.audit = audit;
        this.disabledUsers = disabledUsers;
        this.webSockets = webSockets;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /**
     * Disables or re-enables a user. Disabling takes effect immediately: every refresh token is revoked (no new
     * sessions), the user's still-valid access tokens are refused (Redis marker), and open WebSockets are closed.
     * Open orders are left untouched: the user is locked out, not liquidated.
     */
    public UserProfileResponse setUserEnabled(UUID adminId, UUID userId, boolean enabled) {
        if (adminId.equals(userId)) {
            throw new ExchangeProException(ErrorCode.BUSINESS_RULE_VIOLATION, "You cannot disable your own account");
        }
        UserProfileResponse result = tx.execute(status -> {
            UserProfileResponse user = users.setEnabled(userId, enabled);
            int revoked = enabled ? 0 : refreshTokens.revokeAllBecauseUserDisabled(userId);
            audit.record(enabled ? AuditAction.USER_ENABLED : AuditAction.USER_DISABLED, adminId, null, "USER", userId,
                    Map.of("email", user.email(), "sessionsRevoked", revoked));
            return user;
        });
        try {
            if (enabled) {
                disabledUsers.clear(userId);
            } else {
                disabledUsers.markDisabled(userId);
            }
        } catch (RuntimeException ex) {
            // Committed anyway: the access token still expires within 15 minutes and cannot be refreshed.
            log.warn("Could not update the disabled-user marker for {}: {}", userId, ex.getMessage());
        }
        if (!enabled) {
            webSockets.closeSessionsOfUser(userId);
        }
        return result;
    }

    /** Halts or resumes trading in an instrument. Resting orders stay; only new orders are refused. */
    public InstrumentResponse setTradingEnabled(UUID adminId, String symbol, boolean enabled) {
        return tx.execute(status -> {
            InstrumentResponse instrument = instruments.setTradingEnabled(symbol, enabled);
            audit.record(enabled ? AuditAction.TRADING_RESUMED : AuditAction.TRADING_HALTED, adminId, null,
                    "INSTRUMENT", null, Map.of("symbol", instrument.symbol()));
            return instrument;
        });
    }
}
