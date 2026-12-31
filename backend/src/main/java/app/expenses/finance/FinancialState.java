package app.expenses.finance;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class FinancialState {
    private static final String EFFECTIVE = """
            s.state = 'CONFIRMED' and not exists (select from settlement_reversals r
                where r.settlement_id = s.id and r.state = 'APPROVED')
            """;
    private final JdbcClient jdbc;

    FinancialState(JdbcClient jdbc) { this.jdbc = jdbc; }

    private static final String PENDING_DECISION = """
            (s.state = 'PENDING' or exists (select from settlement_reversals r
                where r.settlement_id = s.id and r.state = 'PENDING'))
            """;

    Snapshot read(UUID context) {
        return readBatch(List.of(context)).get(context);
    }

    Map<UUID, Snapshot> readBatch(List<UUID> contexts) {
        if (contexts.isEmpty()) return Map.of();
        var positions = positions(contexts);
        var payments = transfers("""
                select s.context_id, s.payer_id, s.recipient_id, s.base_minor from settlements s
                where s.context_id in (:contexts) and
                """ + EFFECTIVE, contexts);
        var allocations = transfers("""
                select a.context_id, a.debtor_id, a.creditor_id, a.base_minor from settlement_allocations a
                join settlements s on s.id = a.settlement_id where a.context_id in (:contexts) and
                """ + EFFECTIVE, contexts);
        var result = new HashMap<UUID, Snapshot>();
        for (UUID context : contexts) {
            var expenses = positions.getOrDefault(context, List.of());
            var aggregate = new HashMap<UUID, BigInteger>();
            expenses.forEach(expense -> expense.forEach((id, value) -> aggregate.merge(id, value, BigInteger::add)));
            result.put(context, new Snapshot(BalanceMath.net(aggregate, payments.getOrDefault(context, List.of())),
                    BalanceMath.after(BalanceMath.original(expenses), allocations.getOrDefault(context, List.of()))));
        }
        return result;
    }

    private Map<UUID, List<BalanceMath.Transfer>> transfers(String sql, List<UUID> contexts) {
        var result = new HashMap<UUID, List<BalanceMath.Transfer>>();
        jdbc.sql(sql).param("contexts", contexts).query((row, index) -> new ContextTransfer(
                row.getObject(1, UUID.class), new BalanceMath.Transfer(row.getObject(2, UUID.class),
                row.getObject(3, UUID.class), row.getBigDecimal(4).toBigIntegerExact())))
                .list().forEach(row -> result.computeIfAbsent(row.context(), ignored -> new ArrayList<>()).add(row.transfer()));
        return result;
    }

    private Map<UUID, List<Map<UUID, BigInteger>>> positions(List<UUID> contexts) {
        var lines = jdbc.sql("""
                select context_id, expense_id, participant_id, sum(value) as value from (
                    select e.context_id, e.id as expense_id, p.participant_id, p.base_amount_minor::numeric as value from expenses e
                    join expense_payers p on p.revision_id = e.current_revision_id where e.context_id in (:contexts)
                    union all
                    select e.context_id, e.id, s.participant_id, -s.base_amount_minor::numeric from expenses e
                    join expense_splits s on s.revision_id = e.current_revision_id where e.context_id in (:contexts)
                ) lines group by context_id, expense_id, participant_id
                """).param("contexts", contexts).query((row, index) -> new Position(row.getObject(1, UUID.class),
                row.getObject(2, UUID.class), row.getObject(3, UUID.class), row.getBigDecimal(4).toBigIntegerExact())).list();
        var byContext = new HashMap<UUID, Map<UUID, Map<UUID, BigInteger>>>();
        lines.forEach(line -> byContext.computeIfAbsent(line.context(), ignored -> new HashMap<>())
                .computeIfAbsent(line.expense(), ignored -> new HashMap<>()).put(line.participant(), line.amount()));
        return byContext.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                entry -> new ArrayList<>(entry.getValue().values())));
    }

    public Map<UUID, GroupPosition> groupPositions(Map<UUID, UUID> viewers) {
        if (viewers.isEmpty()) return Map.of();
        var contexts = List.copyOf(viewers.keySet());
        var snapshots = readBatch(contexts);
        var pending = Set.copyOf(jdbc.sql("""
                select distinct s.context_id from settlements s where s.context_id in (:contexts) and
                """ + PENDING_DECISION).param("contexts", contexts).query(UUID.class).list());
        return snapshots.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> {
            var snapshot = entry.getValue();
            var net = snapshot.net().getOrDefault(viewers.get(entry.getKey()), BigInteger.ZERO);
            var status = pending.contains(entry.getKey()) ? SettlementStatus.PENDING
                    : snapshot.original().isEmpty() ? SettlementStatus.SETTLED : SettlementStatus.OUTSTANDING;
            return new GroupPosition(net.toString(), status);
        }));
    }

    public record GroupPosition(String netAmountMinor, SettlementStatus settlementStatus) {}
    public enum SettlementStatus { SETTLED, OUTSTANDING, PENDING }

    public List<String> blockers(UUID context, UUID participant) {
        var reasons = new ArrayList<String>();
        if (read(context).original().stream().anyMatch(edge -> participant == null
                || participant.equals(edge.payer()) || participant.equals(edge.recipient()))) {
            reasons.add("Original debts are still outstanding.");
        }
        boolean unresolved = jdbc.sql("""
                select exists (select from settlements s where s.context_id = :context
                    and
                """ + PENDING_DECISION + """
                    and (cast(:participant as uuid) is null or :participant in (s.payer_id,s.recipient_id)
                        or exists (select from settlement_allocations a where a.settlement_id = s.id
                            and :participant in (a.debtor_id,a.creditor_id))))
                """).param("context", context).param("participant", participant).query(Boolean.class).single();
        if (unresolved) reasons.add("A payment or reversal is still awaiting a decision.");
        return reasons;
    }

    record Snapshot(Map<UUID, BigInteger> net, List<BalanceMath.Transfer> original) {
        List<BalanceMath.Transfer> suggestions() { return BalanceMath.simplified(net); }
    }

    private record ContextTransfer(UUID context, BalanceMath.Transfer transfer) {}
    private record Position(UUID context, UUID expense, UUID participant, BigInteger amount) {}
}
