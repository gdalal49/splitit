package app.expenses.identity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class PlatformAdminController {
    private final PlatformAdminService admin;

    PlatformAdminController(PlatformAdminService admin) {
        this.admin = admin;
    }

    @PostMapping("/abuse-reports")
    @ResponseStatus(HttpStatus.CREATED)
    PlatformAdminService.AbuseReportView fileReport(@AuthenticationPrincipal AccountPrincipal principal,
            @Valid @RequestBody FileAbuseReport body) {
        return admin.fileReport(principal, body.targetAccountId(), body.category(), body.summary());
    }

    @GetMapping("/admin/abuse-reports")
    List<PlatformAdminService.AbuseReportView> listReports(@AuthenticationPrincipal AccountPrincipal principal,
            @RequestParam(required = false) String status) {
        return admin.listReports(principal, status);
    }

    @PostMapping("/admin/abuse-reports/{reportId}/resolve")
    PlatformAdminService.AbuseReportView resolveReport(@AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID reportId, @Valid @RequestBody ResolveReport body) {
        return admin.resolveReport(principal, reportId, body.resolution(), body.note());
    }

    @PostMapping("/admin/accounts/{accountId}/suspend")
    PlatformAdminService.AccountStatus suspend(@AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID accountId, @Valid @RequestBody SuspendRequest body) {
        return admin.suspend(principal, accountId, body.reason());
    }

    @PostMapping("/admin/accounts/{accountId}/restore")
    PlatformAdminService.AccountStatus restore(@AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID accountId, @Valid @RequestBody(required = false) RestoreRequest body) {
        return admin.restore(principal, accountId, body == null ? null : body.note());
    }

    @GetMapping("/admin/audit")
    List<PlatformAdminService.AdminAuditView> listAudit(@AuthenticationPrincipal AccountPrincipal principal) {
        return admin.listAudit(principal);
    }

    record FileAbuseReport(UUID targetAccountId, @NotBlank String category,
            @NotBlank @Size(max = 1000) String summary) {}

    record ResolveReport(@NotBlank String resolution, @Size(max = 500) String note) {}

    record SuspendRequest(@NotBlank @Size(max = 500) String reason) {}

    record RestoreRequest(@Size(max = 500) String note) {}
}
