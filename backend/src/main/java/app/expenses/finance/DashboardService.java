package app.expenses.finance;

import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class DashboardService {
    private final JdbcClient jdbc;
    private final FinancialState financial;

    DashboardService(JdbcClient jdbc, FinancialState financial) {
        this.jdbc = jdbc;
        this.financial = financial;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public View load(UUID actor) {
        var ledgers = loadLedgers(actor);
        var byContext = new HashMap<UUID, Ledger>();
        var contextIds = new ArrayList<UUID>(ledgers.size());
        for (var ledger : ledgers) {
            byContext.put(ledger.contextId(), ledger);
            contextIds.add(ledger.contextId());
        }

        var overview = computeOverview(ledgers, contextIds);
        long pendingInvitations = jdbc.sql("""
                select count(*) from group_invitations i
                join expense_groups g on g.id = i.group_id
                where i.recipient_id = :actor and i.status = 'PENDING'
                  and g.archived_at is null
                  and (i.expires_at is null or i.expires_at > current_timestamp)
                """).param("actor", actor).query(Long.class).single();
        long pendingFriendRequests = jdbc.sql("""
                select count(*) from friend_requests
                where recipient_id = :actor and status = 'PENDING' and ended_at is null
                """).param("actor", actor).query(Long.class).single();
        var pendingPayments = contextIds.isEmpty() ? List.<PendingPayment>of() : loadPendingPayments(actor, byContext, contextIds);
        var recentExpenses = contextIds.isEmpty() ? List.<RecentExpense>of() : loadRecentExpenses(byContext, contextIds);
        var targets = ledgers.stream().filter(Ledger::writable)
                .map(ledger -> new ExpenseTarget(ledger.kind(), ledger.routeId(), ledger.name(), ledger.currency()))
                .toList();
        return new View(overview, pendingInvitations, pendingFriendRequests, pendingPayments, recentExpenses, targets);
    }

    private List<Ledger> loadLedgers(UUID actor) {
        var groups = jdbc.sql("""
                select g.id, g.name, g.base_currency, g.archived_at is null as writable,
                       p.role = 'ADMIN' as admin, p.id as viewer_id
                from expense_groups g join group_participants p on p.group_id = g.id
                where p.account_id = :actor and p.departed_at is null
                order by g.created_at desc, g.id
                """).param("actor", actor).query((row, i) -> {
            UUID id = row.getObject("id", UUID.class);
            return new Ledger(ContextKind.GROUP, id, id, row.getString("name"),
                    row.getString("base_currency"), row.getBoolean("writable"), row.getBoolean("admin"),
                    row.getObject("viewer_id", UUID.class));
        }).list();

        var direct = jdbc.sql("""
                select d.id as context_id,
                       case when d.first_account_id = :actor then d.second_account_id else d.first_account_id end as friend_id,
                       peer.display_name as friend_name,
                       d.base_currency,
                       exists (select from friend_requests f
                               where least(f.sender_id, f.recipient_id) = d.first_account_id
                                 and greatest(f.sender_id, f.recipient_id) = d.second_account_id
                                 and f.status = 'ACCEPTED' and f.ended_at is null) as writable,
                       viewer.id as viewer_id
                from direct_contexts d
                join accounts peer on peer.id = case when d.first_account_id = :actor
                    then d.second_account_id else d.first_account_id end
                join direct_participants viewer on viewer.direct_context_id = d.id and viewer.account_id = :actor
                where d.first_account_id = :actor or d.second_account_id = :actor
                order by friend_id
                """).param("actor", actor).query((row, i) -> new Ledger(
                ContextKind.DIRECT, row.getObject("context_id", UUID.class), row.getObject("friend_id", UUID.class),
                row.getString("friend_name"), row.getString("base_currency"), row.getBoolean("writable"), false,
                row.getObject("viewer_id", UUID.class))).list();

        var all = new ArrayList<Ledger>(groups.size() + direct.size());
        all.addAll(groups);
        all.addAll(direct);
        return all;
    }

    private List<CurrencyOverview> computeOverview(List<Ledger> ledgers, List<UUID> contextIds) {
        if (contextIds.isEmpty()) return List.of();
        var snapshots = financial.readBatch(contextIds);
        var totals = new TreeMap<String, BigInteger[]>();
        for (var ledger : ledgers) {
            var snapshot = snapshots.get(ledger.contextId());
            if (snapshot == null) continue;
            var position = snapshot.net().getOrDefault(ledger.viewerId(), BigInteger.ZERO);
            var bucket = totals.computeIfAbsent(ledger.currency(), ignored -> new BigInteger[] { BigInteger.ZERO, BigInteger.ZERO });
            if (position.signum() < 0) bucket[0] = bucket[0].subtract(position);
            else bucket[1] = bucket[1].add(position);
        }
        return totals.entrySet().stream().map(entry -> {
            String currency = entry.getKey();
            var owe = entry.getValue()[0];
            var owed = entry.getValue()[1];
            return new CurrencyOverview(currency, minorUnits(currency), owe.toString(), owed.toString(), owed.subtract(owe).toString());
        }).toList();
    }

    private List<PendingPayment> loadPendingPayments(UUID actor, Map<UUID, Ledger> byContext, List<UUID> contextIds) {
        var rows = jdbc.sql("""
                select s.id, s.context_id, s.payer_id, s.recipient_id, s.original_minor, s.original_currency,
                       s.state, s.created_at,
                       coalesce(pa.display_name, gp.guest_name) as payer_name,
                       coalesce(gp.account_id, dp.account_id) as payer_account,
                       (dp.id is not null or (gp.id is not null and gp.departed_at is null)) as payer_active,
                       coalesce(ra.display_name, gr.guest_name) as recipient_name,
                       coalesce(gr.account_id, dr.account_id) as recipient_account,
                       (dr.id is not null or (gr.id is not null and gr.departed_at is null)) as recipient_active,
                       rev.requested_by as reversal_requested_by
                from settlements s
                left join group_participants gp on gp.group_id = s.context_id and gp.id = s.payer_id
                left join direct_participants dp on dp.direct_context_id = s.context_id and dp.id = s.payer_id
                left join accounts pa on pa.id = coalesce(gp.account_id, dp.account_id)
                left join group_participants gr on gr.group_id = s.context_id and gr.id = s.recipient_id
                left join direct_participants dr on dr.direct_context_id = s.context_id and dr.id = s.recipient_id
                left join accounts ra on ra.id = coalesce(gr.account_id, dr.account_id)
                left join lateral (
                    select r.requested_by from settlement_reversals r
                    where r.settlement_id = s.id and r.state = 'PENDING'
                    limit 1
                ) rev on true
                where s.context_id in (:contexts)
                  and (s.state = 'PENDING' or rev.requested_by is not null)
                order by s.created_at desc, s.id desc
                """).param("contexts", contextIds).query((row, i) -> new PaymentRow(
                row.getObject("id", UUID.class), row.getObject("context_id", UUID.class),
                row.getObject("payer_id", UUID.class), row.getString("payer_name"),
                row.getObject("payer_account", UUID.class), row.getBoolean("payer_active"),
                row.getObject("recipient_id", UUID.class), row.getString("recipient_name"),
                row.getObject("recipient_account", UUID.class), row.getBoolean("recipient_active"),
                row.getLong("original_minor"), row.getString("original_currency"),
                row.getString("state"), row.getObject("reversal_requested_by", UUID.class))).list();

        var reversalIds = rows.stream().filter(r -> r.reversalRequestedBy() != null).map(PaymentRow::id).toList();
        var inactiveReversalLegs = new HashSet<UUID>();
        if (!reversalIds.isEmpty()) {
            inactiveReversalLegs.addAll(jdbc.sql("""
                    select distinct a.settlement_id
                    from settlement_allocations a
                    left join group_participants gd on gd.group_id = a.context_id and gd.id = a.debtor_id
                    left join direct_participants dd on dd.direct_context_id = a.context_id and dd.id = a.debtor_id
                    left join group_participants gc on gc.group_id = a.context_id and gc.id = a.creditor_id
                    left join direct_participants dc on dc.direct_context_id = a.context_id and dc.id = a.creditor_id
                    where a.settlement_id in (:ids)
                      and ((dd.id is null and (gd.id is null or gd.departed_at is not null))
                        or (dc.id is null and (gc.id is null or gc.departed_at is not null)))
                    """).param("ids", reversalIds).query(UUID.class).list());
        }

        var result = new ArrayList<PendingPayment>();
        for (var row : rows) {
            var ledger = byContext.get(row.contextId());
            boolean writable = ledger.writable() && row.payerActive() && row.recipientActive();
            boolean ownsPayer = actor.equals(row.payerAccount());
            boolean ownsRecipient = actor.equals(row.recipientAccount());
            boolean isGroupAdmin = ledger.kind() == ContextKind.GROUP && ledger.admin();

            boolean canConfirm = writable && row.state().equals("PENDING")
                    && (ownsRecipient || (isGroupAdmin && row.recipientAccount() == null));
            boolean canReject = writable && row.state().equals("PENDING") && ownsRecipient;
            boolean canWithdraw = writable && row.state().equals("PENDING") && ownsPayer;
            boolean canIssueLink = writable && row.state().equals("PENDING")
                    && row.recipientAccount() == null && (isGroupAdmin || ownsPayer);

            boolean needsReversalDecision = false;
            if (row.reversalRequestedBy() != null && writable && !inactiveReversalLegs.contains(row.id())) {
                UUID approverAccount = row.reversalRequestedBy().equals(row.payerAccount())
                        ? row.recipientAccount() : row.payerAccount();
                needsReversalDecision = actor.equals(approverAccount)
                        || (isGroupAdmin && approverAccount == null && !actor.equals(row.reversalRequestedBy()));
            }

            boolean include = canConfirm || needsReversalDecision
                    || (row.state().equals("PENDING") && (canReject || canWithdraw || canIssueLink || ownsPayer || ownsRecipient));
            if (include) {
                result.add(new PendingPayment(ledger.kind(), ledger.routeId(), ledger.name(), row.id(),
                        row.payerName(), row.recipientName(), Long.toString(row.originalMinor()),
                        row.originalCurrency(), minorUnits(row.originalCurrency()), row.state(),
                        canConfirm, needsReversalDecision));
            }
        }
        return result;
    }

    private List<RecentExpense> loadRecentExpenses(Map<UUID, Ledger> byContext, List<UUID> contextIds) {
        return jdbc.sql("""
                select e.id, e.context_id, r.description, r.expense_date, r.original_amount_minor, r.original_currency
                from expenses e join expense_revisions r on r.id = e.current_revision_id
                where e.context_id in (:contexts)
                order by r.expense_date desc, e.id desc
                limit 5
                """).param("contexts", contextIds).query((row, i) -> {
            var ledger = byContext.get(row.getObject("context_id", UUID.class));
            String currency = row.getString("original_currency");
            return new RecentExpense(ledger.kind(), ledger.routeId(), ledger.name(),
                    row.getObject("id", UUID.class), row.getString("description"),
                    row.getObject("expense_date", LocalDate.class),
                    Long.toString(row.getLong("original_amount_minor")), currency, minorUnits(currency));
        }).list();
    }

    private static int minorUnits(String currency) {
        return Currency.getInstance(currency).getDefaultFractionDigits();
    }

    enum ContextKind { GROUP, DIRECT }

    record View(List<CurrencyOverview> overview, long pendingInvitations, long pendingFriendRequests,
            List<PendingPayment> pendingPayments, List<RecentExpense> recentExpenses,
            List<ExpenseTarget> expenseTargets) {}

    record CurrencyOverview(String currency, int minorUnits, String owedByYouMinor, String owedToYouMinor, String netMinor) {}

    record PendingPayment(ContextKind contextKind, UUID contextId, String contextName, UUID paymentId,
            String payerName, String recipientName, String amountMinor, String currency, int minorUnits,
            String state, boolean canConfirm, boolean needsReversalDecision) {}

    record RecentExpense(ContextKind contextKind, UUID contextId, String contextName, UUID expenseId,
            String description, LocalDate date, String amountMinor, String currency, int minorUnits) {}

    record ExpenseTarget(ContextKind kind, UUID id, String name, String currency) {}

    private record Ledger(ContextKind kind, UUID contextId, UUID routeId, String name, String currency,
            boolean writable, boolean admin, UUID viewerId) {}

    private record PaymentRow(UUID id, UUID contextId, UUID payerId, String payerName, UUID payerAccount,
            boolean payerActive, UUID recipientId, String recipientName, UUID recipientAccount,
            boolean recipientActive, long originalMinor, String originalCurrency, String state,
            UUID reversalRequestedBy) {}
}
