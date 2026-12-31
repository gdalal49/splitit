package app.expenses.expense;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;

final class ExpenseAllocation {
    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
    private static final int PERCENT_SCALE = 6;
    private static final BigInteger PERCENT_DENOMINATOR = BigInteger.valueOf(100_000_000L);
    private static final Pattern MINOR = Pattern.compile("[0-9]{1,19}");
    private static final Pattern PERCENT = Pattern.compile("[0-9]{1,3}(?:\\.[0-9]{1,6})?");

    private ExpenseAllocation() {}

    static Allocation calculate(String amountMinor, Strategy strategy, List<Payer> payers, List<Split> participants) {
        long total = minor(amountMinor, "Expense amount");
        if (total <= 0) throw new IllegalArgumentException("Expense amount must be positive.");
        requireDistinct(payers, Payer::participantId, "payers");
        requireDistinct(participants, Split::participantId, "split participants");
        var payments = payers.stream().map(payer -> {
            long paid = minor(payer.amountMinor(), "Payer amount");
            if (paid <= 0) throw new IllegalArgumentException("Each payer amount must be positive.");
            return new Paid(payer.participantId(), paid);
        }).sorted(Comparator.comparing(row -> row.participantId().toString())).toList();
        requireTotal(payments.stream().map(Paid::minor).toList(), total, "Payer amounts must equal the expense amount.");

        var ordered = participants.stream().sorted(Comparator.comparing(row -> row.participantId().toString())).toList();
        var shares = switch (strategy) {
            case EXACT -> exact(total, ordered);
            case EQUAL -> weighted(total, ordered, false);
            case PERCENTAGE -> weighted(total, ordered, true);
        };
        return new Allocation(total, payments, shares);
    }

    private static List<Share> exact(long total, List<Split> splits) {
        var shares = splits.stream().map(split -> {
            if (split.percentage() != null) throw new IllegalArgumentException("Enter only amounts for an exact split.");
            return new Share(split.participantId(), minor(split.amountMinor(), "Split amount"), null);
        }).toList();
        requireTotal(shares.stream().map(Share::minor).toList(), total, "Split amounts must equal the expense amount.");
        return shares;
    }

    private static List<Share> weighted(long total, List<Split> splits, boolean percentages) {
        var weights = splits.stream().map(split -> {
            if (split.amountMinor() != null || (!percentages && split.percentage() != null)) {
                throw new IllegalArgumentException(percentages ? "Enter only percentages for a percentage split."
                        : "An equal split takes only participant selections.");
            }
            return percentages ? percent(split.percentage()) : BigDecimal.ONE;
        }).toList();
        if (percentages && weights.stream().reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(ONE_HUNDRED) != 0) {
            throw new IllegalArgumentException("Split percentages must add up to 100%.");
        }

        BigInteger denominator = percentages ? PERCENT_DENOMINATOR : BigInteger.valueOf(splits.size());
        BigInteger amount = BigInteger.valueOf(total);
        var quotas = java.util.stream.IntStream.range(0, splits.size()).mapToObj(index -> {
            var weight = weights.get(index);
            var numerator = percentages ? weight.movePointRight(PERCENT_SCALE).toBigIntegerExact() : BigInteger.ONE;
            var division = amount.multiply(numerator).divideAndRemainder(denominator);
            return new Quota(splits.get(index).participantId(), division[0].longValueExact(), division[1],
                    percentages ? weight : null);
        }).toList();
        long remaining = total - quotas.stream().mapToLong(Quota::floor).sum();
        Set<UUID> extra = new HashSet<>();
        quotas.stream().sorted(Comparator.comparing(Quota::remainder).reversed()
                        .thenComparing(quota -> quota.participantId().toString()))
                .limit(remaining).forEach(quota -> extra.add(quota.participantId()));
        return quotas.stream().map(quota -> new Share(quota.participantId(),
                quota.floor() + (extra.contains(quota.participantId()) ? 1 : 0), quota.percentage())).toList();
    }

    private static BigDecimal percent(String value) {
        if (value == null || !PERCENT.matcher(value).matches()) {
            throw new IllegalArgumentException("Enter percentages with up to six decimal places.");
        }
        var percentage = new BigDecimal(value).stripTrailingZeros();
        if (percentage.signum() <= 0 || percentage.compareTo(ONE_HUNDRED) > 0) {
            throw new IllegalArgumentException("Each percentage must be greater than zero and at most 100%.");
        }
        return percentage;
    }

    private static long minor(String value, String field) {
        if (value == null || !MINOR.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " must be a whole number of minor units.");
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException error) {
            throw new IllegalArgumentException(field + " exceeds the supported amount.");
        }
    }

    private static void requireTotal(List<Long> amounts, long total, String error) {
        var sum = amounts.stream().map(BigInteger::valueOf).reduce(BigInteger.ZERO, BigInteger::add);
        if (!sum.equals(BigInteger.valueOf(total))) throw new IllegalArgumentException(error);
    }

    private static <T> void requireDistinct(List<T> rows, Function<T, UUID> identifier, String label) {
        if (rows.isEmpty()) throw new IllegalArgumentException("Choose one or more " + label + ".");
        Set<UUID> ids = new HashSet<>();
        for (T row : rows) {
            var id = identifier.apply(row);
            if (id == null || !ids.add(id)) throw new IllegalArgumentException("Choose distinct " + label + ".");
        }
    }

    enum Strategy { EQUAL, EXACT, PERCENTAGE }
    record Payer(UUID participantId, String amountMinor) {}
    record Split(UUID participantId, String amountMinor, String percentage) {}
    record Paid(UUID participantId, long minor) {}
    record Share(UUID participantId, long minor, BigDecimal percentage) {}
    record Allocation(long total, List<Paid> payers, List<Share> shares) {}
    private record Quota(UUID participantId, long floor, BigInteger remainder, BigDecimal percentage) {}
}
