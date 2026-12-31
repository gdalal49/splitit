package app.expenses.finance;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class BalanceMathTest {
    private static final UUID A = new UUID(0, 1);
    private static final UUID B = new UUID(0, 2);
    private static final UUID C = new UUID(0, 3);
    private static final UUID D = new UUID(0, 4);

    @Test
    void confirmedPaymentsReduceThePayerDebtAndRecipientCredit() {
        var positions = Map.of(A, money(-100), B, money(100), C, money(0));
        var net = BalanceMath.net(positions, List.of(debt(A, B, 60)));
        assertThat(net).containsExactlyInAnyOrderEntriesOf(Map.of(A, money(-40), B, money(40), C, money(0)));
        assertThat(net.values().stream().reduce(BigInteger.ZERO, BigInteger::add)).isZero();
    }

    @Test
    void greedySuggestionsHaveStableTiesAndPreserveEveryNetPosition() {
        var positions = Map.of(A, money(-100), B, money(-60), C, money(80), D, money(80));
        var suggestions = BalanceMath.simplified(positions);
        assertThat(suggestions).containsExactly(debt(A, C, 80), debt(B, D, 60), debt(A, D, 20));
        var cleared = BalanceMath.net(positions, suggestions);
        assertThat(cleared.values()).allMatch(value -> value.signum() == 0);
    }

    @Test
    void netAndSuggestionsCanExceedTheSizeOfAnySinglePayment() {
        BigInteger total = BigInteger.valueOf(Long.MAX_VALUE).multiply(BigInteger.TWO);
        assertThat(BalanceMath.simplified(Map.of(A, total.negate(), B, total)))
                .containsExactly(new BalanceMath.Transfer(A, B, total));
    }

    @Test
    void anIndirectPartialPaymentReducesBothOriginalLegs() {
        var original = List.of(debt(A, B, 100), debt(B, C, 100));
        var applied = BalanceMath.allocate(original, debt(A, C, 60), true);
        assertThat(applied).containsExactly(debt(A, B, 60), debt(B, C, 60));
        assertThat(BalanceMath.after(original, applied)).containsExactly(debt(A, B, 40), debt(B, C, 40));
    }

    @Test
    void allocationUsesUuidTiesAndRecordsAnUnmatchedEndpointAdjustment() {
        var original = List.of(debt(A, B, 40), debt(A, C, 20), debt(B, D, 40), debt(C, D, 20));
        var applied = BalanceMath.allocate(original, debt(A, D, 80), true);
        assertThat(applied).containsExactly(debt(A, B, 40), debt(A, C, 20), debt(A, D, 20), debt(B, D, 40), debt(C, D, 20));
        assertThat(BalanceMath.after(original, applied)).containsExactly(debt(D, A, 20));
    }

    @Test
    void perExpenseMatchingIsStableAndNetsReverseEdgesAcrossExpenses() {
        var result = BalanceMath.original(List.of(Map.of(A, money(60), B, money(40), C, money(-50), D, money(-50)),
                Map.of(A, money(-10), C, money(10))));
        assertThat(result).containsExactly(debt(C, A, 40), debt(D, A, 10), debt(D, B, 40));
    }

    private static BigInteger money(long value) {
        return BigInteger.valueOf(value);
    }

    private static BalanceMath.Transfer debt(UUID payer, UUID recipient, long amount) {
        return new BalanceMath.Transfer(payer, recipient, money(amount));
    }
}
