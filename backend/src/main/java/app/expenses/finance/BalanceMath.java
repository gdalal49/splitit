package app.expenses.finance;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.UUID;

final class BalanceMath {
    static final Comparator<UUID> IDS = Comparator.comparing(UUID::toString);
    private static final Comparator<Transfer> ORDER = Comparator.comparing(Transfer::payer, IDS).thenComparing(Transfer::recipient, IDS);
    private static final Comparator<Position> LARGEST = Comparator.comparing(Position::amount).reversed().thenComparing(Position::id, IDS);

    private BalanceMath() {}

    static Map<UUID, BigInteger> net(Map<UUID, BigInteger> positions, List<Transfer> payments) {
        var result = new HashMap<>(positions);
        for (var payment : payments) {
            result.merge(payment.payer(), payment.amount(), BigInteger::add);
            result.merge(payment.recipient(), payment.amount().negate(), BigInteger::add);
        }
        return result;
    }

    static List<Transfer> original(List<Map<UUID, BigInteger>> expenses) {
        var graph = new Graph();
        for (var expense : expenses) {
            match(expense, Comparator.comparing(Position::id, IDS)).forEach(graph::add);
        }
        return graph.edges();
    }

    static List<Transfer> simplified(Map<UUID, BigInteger> positions) {
        return match(positions, LARGEST);
    }

    private static List<Transfer> match(Map<UUID, BigInteger> positions, Comparator<Position> order) {
        var debtors = new PriorityQueue<>(order);
        var creditors = new PriorityQueue<>(order);
        positions.forEach((id, amount) -> {
            if (amount.signum() < 0) debtors.add(new Position(id, amount.negate()));
            if (amount.signum() > 0) creditors.add(new Position(id, amount));
        });
        var result = new ArrayList<Transfer>();
        while (!debtors.isEmpty() && !creditors.isEmpty()) {
            var debtor = debtors.remove();
            var creditor = creditors.remove();
            var amount = debtor.amount().min(creditor.amount());
            result.add(new Transfer(debtor.id(), creditor.id(), amount));
            if (debtor.amount().compareTo(amount) > 0) debtors.add(new Position(debtor.id(), debtor.amount().subtract(amount)));
            if (creditor.amount().compareTo(amount) > 0) creditors.add(new Position(creditor.id(), creditor.amount().subtract(amount)));
        }
        if (!debtors.isEmpty() || !creditors.isEmpty()) throw new IllegalStateException("Financial positions do not sum to zero");
        return result;
    }

    static List<Transfer> allocate(List<Transfer> original, Transfer payment, boolean suggested) {
        if (!suggested) return List.of(payment);
        var graph = new Graph(original);
        var applied = new Graph();
        var remaining = payment.amount();
        while (remaining.signum() > 0) {
            var path = path(graph, payment.payer(), payment.recipient());
            if (path.isEmpty()) {
                applied.add(new Transfer(payment.payer(), payment.recipient(), remaining));
                break;
            }
            var amount = path.stream().map(Transfer::amount).reduce(remaining, BigInteger::min);
            for (var edge : path) {
                var allocation = new Transfer(edge.payer(), edge.recipient(), amount);
                graph.add(allocation.reversed());
                applied.add(allocation);
            }
            remaining = remaining.subtract(amount);
        }
        // Keep the stored leg order stable, with the endpoint adjustment sorted like any other leg.
        return applied.edges();
    }

    static List<Transfer> after(List<Transfer> original, List<Transfer> allocations) {
        var graph = new Graph(original);
        allocations.stream().map(Transfer::reversed).forEach(graph::add);
        return graph.edges();
    }

    private static List<Transfer> path(Graph graph, UUID source, UUID target) {
        var outgoing = new LinkedHashMap<UUID, List<Transfer>>();
        for (var edge : graph.edges()) outgoing.computeIfAbsent(edge.payer(), ignored -> new ArrayList<>()).add(edge);
        var queue = new ArrayDeque<UUID>();
        var previous = new HashMap<UUID, Transfer>();
        previous.put(source, null);
        queue.add(source);
        while (!queue.isEmpty() && !previous.containsKey(target)) {
            for (var edge : outgoing.getOrDefault(queue.remove(), List.of())) {
                if (!previous.containsKey(edge.recipient())) {
                    previous.put(edge.recipient(), edge);
                    queue.add(edge.recipient());
                }
            }
        }
        if (!previous.containsKey(target)) return List.of();
        var path = new ArrayList<Transfer>();
        for (UUID at = target; !at.equals(source); at = previous.get(at).payer()) path.add(previous.get(at));
        return path.reversed();
    }

    record Transfer(UUID payer, UUID recipient, BigInteger amount) {
        Transfer reversed() { return new Transfer(recipient, payer, amount); }
    }

    private record Position(UUID id, BigInteger amount) {}
    private record Pair(UUID first, UUID second) {}

    private static final class Graph {
        private final Map<Pair, BigInteger> pairs = new HashMap<>();

        private Graph() {}

        private Graph(List<Transfer> edges) { edges.forEach(this::add); }

        private void add(Transfer edge) {
            boolean forward = IDS.compare(edge.payer(), edge.recipient()) < 0;
            var pair = forward ? new Pair(edge.payer(), edge.recipient()) : new Pair(edge.recipient(), edge.payer());
            pairs.merge(pair, forward ? edge.amount() : edge.amount().negate(), BigInteger::add);
        }

        private List<Transfer> edges() {
            return pairs.entrySet().stream().filter(entry -> entry.getValue().signum() != 0).map(entry -> {
                var pair = entry.getKey();
                var amount = entry.getValue();
                return amount.signum() > 0 ? new Transfer(pair.first(), pair.second(), amount)
                        : new Transfer(pair.second(), pair.first(), amount.negate());
            }).sorted(ORDER).toList();
        }
    }
}
