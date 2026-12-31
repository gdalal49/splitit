package app.expenses.finance;

import java.math.BigInteger;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class Balances {
    private final FinanceContexts contexts;
    private final FinancialState data;

    Balances(FinanceContexts contexts, FinancialState data) {
        this.contexts = contexts;
        this.data = data;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public View view(UUID actor, UUID context, boolean group) {
        var scope = group ? contexts.group(actor, context, false) : contexts.direct(actor, context, false);
        var state = data.read(scope.id());
        var positions = scope.people().stream().map(person -> new Position(person.id(), person.displayName(),
                person.active(), person.accountId() == null, state.net().getOrDefault(person.id(), BigInteger.ZERO).toString())).toList();
        return new View(scope.currency(), scope.actorParticipant(), scope.admin(), scope.writable(), scope.simplified(), positions,
                transferViews(state.original()), group ? transferViews(state.suggestions()) : List.of());
    }

    @Transactional
    public void mode(UUID actor, UUID group, boolean simplified) { contexts.mode(group, actor, simplified); }

    private static List<Transfer> transferViews(List<BalanceMath.Transfer> edges) {
        return edges.stream().map(edge -> new Transfer(edge.payer(), edge.recipient(), edge.amount().toString())).toList();
    }

    record View(String currency, UUID viewerId, boolean admin, boolean writable, boolean simplified, List<Position> net,
            List<Transfer> original, List<Transfer> suggestions) {}
    record Position(UUID participantId, String name, boolean active, boolean guest, String amountMinor) {}
    record Transfer(UUID payerId, UUID recipientId, String amountMinor) {}
}
