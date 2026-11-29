package com.exchangepro.account;

import com.exchangepro.auth.CurrentUserId;
import com.exchangepro.common.web.PageResponse;
import com.exchangepro.ledger.LedgerEntryResponse;
import com.exchangepro.ledger.LedgerService;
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
@RequestMapping("/api/v1/accounts")
@Tag(name = "Accounts")
@SecurityRequirement(name = "bearerAuth")
@Validated
public class AccountController {

    private final AccountService accountService;
    private final LedgerService ledgerService;

    public AccountController(AccountService accountService, LedgerService ledgerService) {
        this.accountService = accountService;
        this.ledgerService = ledgerService;
    }

    /** The caller's own account. The user id comes from the access token, never from the request. */
    @GetMapping("/me")
    @Operation(summary = "Get the current user's virtual trading account and balances")
    public AccountResponse myAccount(@CurrentUserId UUID userId) {
        return accountService.getAccountForUser(userId);
    }

    /** Every cash movement on the account, newest first: the double-entry ledger lines. */
    @GetMapping("/me/ledger")
    @Operation(summary = "Account statement: the ledger entries of the current user's account")
    public PageResponse<LedgerEntryResponse> myLedger(@CurrentUserId UUID userId,
                                                      @RequestParam(defaultValue = "0") @Min(0) int page,
                                                      @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return PageResponse.of(ledgerService.statement(accountService.accountIdForUser(userId),
                PageRequest.of(page, size)));
    }
}
