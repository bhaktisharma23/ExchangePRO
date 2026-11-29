package com.exchangepro.admin;

import com.exchangepro.audit.AuditEventResponse;
import com.exchangepro.audit.AuditService;
import com.exchangepro.common.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Financial integrity tools for administrators (read-only). The full admin dashboard arrives in Phase 9. */
@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "Admin")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasRole('ADMIN')")
@Validated
public class AdminLedgerController {

    private final ReconciliationService reconciliation;
    private final AuditService audit;

    public AdminLedgerController(ReconciliationService reconciliation, AuditService audit) {
        this.reconciliation = reconciliation;
        this.audit = audit;
    }

    @GetMapping("/ledger/reconciliation")
    @Operation(summary = "Check that balances, ledger, open orders and positions all agree (ADMIN only)")
    public ReconciliationService.Report reconcile() {
        return reconciliation.reconcile();
    }

    @GetMapping("/audit")
    @Operation(summary = "Audit log, newest first; filter by account or entity (ADMIN only)")
    public PageResponse<AuditEventResponse> auditLog(@RequestParam(required = false) UUID accountId,
                                                     @RequestParam(required = false) UUID entityId,
                                                     @RequestParam(defaultValue = "0") @Min(0) int page,
                                                     @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return PageResponse.of(audit.list(accountId, entityId, PageRequest.of(page, size)));
    }
}
