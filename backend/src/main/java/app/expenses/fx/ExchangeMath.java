package app.expenses.fx;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class ExchangeMath {
    private ExchangeMath() {}

    static int digits(String code) {
        int digits = Currency.getInstance(code).getDefaultFractionDigits();
        if (digits < 0) throw new IllegalArgumentException("Choose a supported currency.");
        return digits;
    }

    static long convert(long original, String from, String to, BigDecimal rate, RoundingMode rounding) {
        try {
            long total = BigDecimal.valueOf(original)
                    .scaleByPowerOfTen(digits(to) - digits(from))
                    .multiply(rate).setScale(0, rounding).longValueExact();
            if (total > 0) return total;
        } catch (ArithmeticException error) {
            throw new IllegalArgumentException("The converted amount exceeds the supported range.", error);
        }
        throw new IllegalArgumentException("The converted amount must be at least one base minor unit.");
    }

    static Map<UUID, Long> distribute(long originalTotal, long convertedTotal, List<Line> lines) {
        var apportioned = new HashMap<UUID, Long>();
        var remainders = new ArrayList<Remainder>();
        BigInteger total = BigInteger.valueOf(originalTotal);
        BigInteger converted = BigInteger.valueOf(convertedTotal);
        long left = convertedTotal;
        for (var line : lines) {
            var fraction = converted.multiply(BigInteger.valueOf(line.amount())).divideAndRemainder(total);
            long share = fraction[0].longValueExact();
            apportioned.put(line.participant(), share);
            left -= share;
            remainders.add(new Remainder(line.participant(), fraction[1]));
        }
        remainders.sort(Comparator.comparing(Remainder::fraction).reversed()
                .thenComparing(item -> item.participant().toString()));
        for (int i = 0; i < left; i++) {
            apportioned.merge(remainders.get(i).participant(), 1L, Long::sum);
        }
        return apportioned;
    }

    record Line(UUID participant, long amount) {}
    private record Remainder(UUID participant, BigInteger fraction) {}
}
