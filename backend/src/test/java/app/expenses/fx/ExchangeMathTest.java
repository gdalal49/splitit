package app.expenses.fx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class ExchangeMathTest {
    private static final UUID A = new UUID(0, 1);
    private static final UUID B = new UUID(0, 2);
    private static final UUID C = new UUID(0, 3);

    @Test
    void convertsBetweenZeroAndThreeDecimalCurrencies() {
        assertThat(ExchangeMath.convert(250, "JPY", "KWD", new BigDecimal("0.002"), RoundingMode.HALF_EVEN)).isEqualTo(500);
        assertThat(ExchangeMath.convert(500, "KWD", "JPY", new BigDecimal("500"), RoundingMode.HALF_EVEN)).isEqualTo(250);
    }

    @Test
    void distributesTheSameActualBaseTotalAcrossPayersAndSplitParticipants() {
        assertThat(ExchangeMath.distribute(9, 333, List.of(new ExchangeMath.Line(A, 6), new ExchangeMath.Line(B, 3))))
                .containsEntry(A, 222L).containsEntry(B, 111L);
        assertThat(ExchangeMath.distribute(9, 333, List.of(new ExchangeMath.Line(B, 3), new ExchangeMath.Line(C, 6))))
                .containsEntry(B, 111L).containsEntry(C, 222L);
    }

    @Test
    void halfEvenRoundsOnceAndAllowsZeroConvertedLines() {
        assertThat(ExchangeMath.convert(100, "USD", "INR", new BigDecimal("1.005"), RoundingMode.HALF_EVEN)).isEqualTo(100);
        assertThat(ExchangeMath.convert(100, "USD", "INR", new BigDecimal("1.015"), RoundingMode.HALF_EVEN)).isEqualTo(102);
        assertThat(ExchangeMath.distribute(3, 1, List.of(new ExchangeMath.Line(C, 1), new ExchangeMath.Line(B, 1),
                new ExchangeMath.Line(A, 1)))).containsEntry(A, 1L).containsEntry(B, 0L).containsEntry(C, 0L);
        assertThatThrownBy(() -> ExchangeMath.convert(1, "USD", "JPY", new BigDecimal("49"), RoundingMode.HALF_EVEN))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnrepresentableTransactionTotals() {
        assertThatThrownBy(() -> ExchangeMath.convert(Long.MAX_VALUE, "USD", "EUR", BigDecimal.TEN, RoundingMode.HALF_EVEN))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
