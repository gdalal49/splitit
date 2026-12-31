package app.expenses.identity;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class PlatformAdminService {
    private static final Set<String> VALID_CATEGORIES = Set.of("SPAM", "HARASSMENT", "IMPERSONATION", "OTHER");
    private static final Set<String> VALID_RESOLUTIONS = Set.of("RESOLVED", "DISMISSED");

    private final AccountRepository accounts;
    private final JdbcClient jdbc;
    private final Clock clock;

    PlatformAdminService(AccountRepository accounts, JdbcClient jdbc, Clock clock) {
        this.accounts = accounts;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public AbuseReportView fileReport(AccountPrincipal reporter, UUID targetAccountId, String category, String summary) {
        String normalizedCategory = category == null ? "" : category.strip().toUpperCase();
        if (!VALID_CATEGORIES.contains(normalizedCategory)) {
            throw new IdentityProblem(HttpStatus.BAD_REQUEST, "invalid-report",
                    "Use SPAM, HARASSMENT, IMPERSONATION or OTHER for the report category.");
        }
        String cleanSummary = summary == null ? "" : summary.strip();
        if (cleanSummary.isEmpty() || cleanSummary.length() > 1000) {
            throw new IdentityProblem(HttpStatus.BAD_REQUEST, "invalid-report",
                    "Describe the issue in 1 to 1000 characters.");
        }
        if (targetAccountId != null && !accounts.existsById(targetAccountId)) {
            throw new IdentityProblem(HttpStatus.NOT_FOUND, "account-not-found", "Target account was not found.");
        }
        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        jdbc.sql("""
                insert into abuse_reports (id, reporter_account_id, target_account_id, category, summary, status, created_at)
                values (:id, :reporter, :target, :category, :summary, 'OPEN', :now)
                """)
                .param("id", id)
                .param("reporter", reporter.accountId())
                .param("target", targetAccountId)
                .param("category", normalizedCategory)
                .param("summary", cleanSummary)
                .param("now", Timestamp.from(now))
                .update();
        return new AbuseReportView(id, reporter.accountId(), targetAccountId, normalizedCategory, cleanSummary,
                "OPEN", null, null, null, now);
    }

    @Transactional(readOnly = true)
    public List<AbuseReportView> listReports(AccountPrincipal admin, String statusFilter) {
        requireAdmin(admin);
        String status = statusFilter == null || statusFilter.isBlank() ? null : statusFilter.strip().toUpperCase();
        return jdbc.sql("""
                select id, reporter_account_id, target_account_id, category, summary, status,
                       resolution_note, resolved_by, resolved_at, created_at
                from abuse_reports
                where cast(:status as text) is null or status = :status
                order by created_at desc
                limit 100
                """).param("status", status).query(AbuseReportView.class).list();
    }

    @Transactional
    public AbuseReportView resolveReport(AccountPrincipal admin, UUID reportId, String resolution, String note) {
        requireAdmin(admin);
        String status = resolution == null ? "" : resolution.strip().toUpperCase();
        if (!VALID_RESOLUTIONS.contains(status)) {
            throw new IdentityProblem(HttpStatus.BAD_REQUEST, "invalid-report",
                    "Use RESOLVED or DISMISSED.");
        }
        String cleanNote = note == null ? null : note.strip();
        if (cleanNote != null && cleanNote.length() > 500) {
            throw new IdentityProblem(HttpStatus.BAD_REQUEST, "invalid-report",
                    "Keep resolution notes under 500 characters.");
        }
        Instant now = clock.instant();
        var updated = jdbc.sql("""
                update abuse_reports
                set status = :status, resolution_note = :note, resolved_by = :admin, resolved_at = :now
                where id = :id
                returning id, reporter_account_id, target_account_id, category, summary, status,
                          resolution_note, resolved_by, resolved_at, created_at
                """)
                .param("status", status)
                .param("note", cleanNote)
                .param("admin", admin.accountId())
                .param("now", Timestamp.from(now))
                .param("id", reportId)
                .query(AbuseReportView.class)
                .optional()
                .orElseThrow(() -> new IdentityProblem(HttpStatus.NOT_FOUND, "report-not-found", "Abuse report was not found."));
        audit(admin.accountId(), "ABUSE_REPORT_" + status, updated.targetAccountId(), reportId, "SUCCESS", cleanNote, now);
        return updated;
    }

    @Transactional
    public AccountStatus suspend(AccountPrincipal admin, UUID targetAccountId, String reason) {
        requireAdmin(admin);
        if (admin.accountId().equals(targetAccountId)) {
            throw new IdentityProblem(HttpStatus.BAD_REQUEST, "cannot-suspend-self",
                    "You cannot suspend your own administrator account.");
        }
        String cleanReason = reason == null ? "" : reason.strip();
        if (cleanReason.isEmpty() || cleanReason.length() > 500) {
            throw new IdentityProblem(HttpStatus.BAD_REQUEST, "invalid-reason",
                    "Provide a suspension reason between 1 and 500 characters.");
        }
        Account target = accounts.findForUpdate(targetAccountId)
                .orElseThrow(() -> new IdentityProblem(HttpStatus.NOT_FOUND, "account-not-found", "Account was not found."));
        Instant now = clock.instant();
        target.suspendedAt = now;
        target.suspendedReason = cleanReason;
        // Bump session revision and immediately delete every active session row for the suspended account.
        target.sessionRevision++;
        jdbc.sql("delete from spring_session where principal_name = :principal")
                .param("principal", target.id.toString()).update();
        audit(admin.accountId(), "ACCOUNT_SUSPENDED", target.id, null, "SUCCESS", cleanReason, now);
        return new AccountStatus(target.id, true, now, cleanReason);
    }

    @Transactional
    public AccountStatus restore(AccountPrincipal admin, UUID targetAccountId, String note) {
        requireAdmin(admin);
        String cleanNote = note == null ? null : note.strip();
        if (cleanNote != null && cleanNote.length() > 500) {
            throw new IdentityProblem(HttpStatus.BAD_REQUEST, "invalid-reason",
                    "Keep restoration notes under 500 characters.");
        }
        Account target = accounts.findForUpdate(targetAccountId)
                .orElseThrow(() -> new IdentityProblem(HttpStatus.NOT_FOUND, "account-not-found", "Account was not found."));
        Instant now = clock.instant();
        target.suspendedAt = null;
        target.suspendedReason = null;
        audit(admin.accountId(), "ACCOUNT_RESTORED", target.id, null, "SUCCESS", cleanNote, now);
        return new AccountStatus(target.id, false, null, null);
    }

    @Transactional(readOnly = true)
    public List<AdminAuditView> listAudit(AccountPrincipal admin) {
        requireAdmin(admin);
        return jdbc.sql("""
                select id, actor_account_id, action, target_account_id, target_report_id, outcome, note, occurred_at
                from admin_audit
                order by occurred_at desc
                limit 200
                """).query(AdminAuditView.class).list();
    }

    private void requireAdmin(AccountPrincipal principal) {
        Account account = accounts.findById(principal.accountId()).orElseThrow(IdentityProblem::signInRequired);
        if (!account.platformAdmin || account.suspendedAt != null) {
            throw new IdentityProblem(HttpStatus.FORBIDDEN, "forbidden", "This resource is unavailable.");
        }
    }

    private void audit(UUID actorId, String action, UUID targetAccountId, UUID targetReportId,
            String outcome, String note, Instant now) {
        jdbc.sql("""
                insert into admin_audit (id, actor_account_id, action, target_account_id, target_report_id, outcome, note, occurred_at)
                values (:id, :actor, :action, :targetAccount, :targetReport, :outcome, :note, :now)
                """)
                .param("id", UUID.randomUUID())
                .param("actor", actorId)
                .param("action", action)
                .param("targetAccount", targetAccountId)
                .param("targetReport", targetReportId)
                .param("outcome", outcome)
                .param("note", note)
                .param("now", Timestamp.from(now))
                .update();
    }

    record AbuseReportView(UUID id, UUID reporterAccountId, UUID targetAccountId, String category,
            String summary, String status, String resolutionNote, UUID resolvedBy,
            Instant resolvedAt, Instant createdAt) {}

    record AccountStatus(UUID accountId, boolean suspended, Instant suspendedAt, String reason) {}

    record AdminAuditView(UUID id, UUID actorAccountId, String action, UUID targetAccountId,
            UUID targetReportId, String outcome, String note, Instant occurredAt) {}
}
