package app.expenses.expense;

import static app.expenses.expense.ExpenseAllocation.Strategy.EQUAL;
import static app.expenses.expense.ExpenseAllocation.Strategy.EXACT;
import static app.expenses.expense.ExpenseAllocation.Strategy.PERCENTAGE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class ExpenseAllocationTest {
    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID C = UUID.fromString("80000000-0000-0000-0000-000000000003");
    private static final UUID D = UUID.fromString("ffffffff-0000-0000-0000-000000000004");

    @Test
    void twoPayersCanFundAnExactSplitEvenIfOnePayerDoesNotShareTheExpense() {
        var allocation = ExpenseAllocation.calculate("100", EXACT, List.of(pay(A, "40"), pay(D, "60")),
                List.of(exact(A, "20"), exact(B, "35"), exact(C, "45")));
        assertThat(allocation.total()).isEqualTo(100);
        assertThat(allocation.payers()).extracting(ExpenseAllocation.Paid::minor).containsExactly(40L, 60L);
        assertThat(allocation.shares()).extracting(ExpenseAllocation.Share::minor).containsExactly(20L, 35L, 45L);
        assertThat(allocation.shares()).extracting(ExpenseAllocation.Share::participantId).doesNotContain(D);
    }

    @Test
    void rejectsPayerAndExactSplitTotalsIndependently() {
        assertThatIllegalArgumentException().isThrownBy(() -> ExpenseAllocation.calculate("100", EXACT,
                List.of(pay(A, "99")), List.of(exact(B, "100"))));
        assertThatIllegalArgumentException().isThrownBy(() -> ExpenseAllocation.calculate("100", EXACT,
                List.of(pay(A, "100")), List.of(exact(B, "99"))));
    }

    @Test
    void equalSplitConservesMinorUnitsAndIsIndependentOfInputOrder() {
        var first = ExpenseAllocation.calculate("100", EQUAL, List.of(pay(D, "100")),
                List.of(selected(C), selected(A), selected(B)));
        var second = ExpenseAllocation.calculate("100", EQUAL, List.of(pay(D, "100")),
                List.of(selected(B), selected(C), selected(A)));
        assertThat(first).isEqualTo(second);
        assertThat(first.shares()).extracting(ExpenseAllocation.Share::minor).containsExactly(34L, 33L, 33L);
        var tiny = ExpenseAllocation.calculate("1", EQUAL, List.of(pay(D, "1")), List.of(selected(C), selected(B)));
        assertThat(tiny.shares()).extracting(ExpenseAllocation.Share::minor).containsExactly(1L, 0L);
    }

    @Test
    void percentageSplitUsesExactDecimalInputsAndNeverLosesMinorUnits() {
        var allocation = ExpenseAllocation.calculate("101", PERCENTAGE, List.of(pay(A, "101")),
                List.of(percentage(A, "12.50"), percentage(C, "87.5")));
        assertThat(allocation.shares()).extracting(ExpenseAllocation.Share::minor).containsExactly(13L, 88L);
        assertThat(allocation.shares().stream().mapToLong(ExpenseAllocation.Share::minor).sum()).isEqualTo(101);
        assertThatIllegalArgumentException().isThrownBy(() -> ExpenseAllocation.calculate("101", PERCENTAGE,
                List.of(pay(A, "101")), List.of(percentage(A, "25"), percentage(B, "74.999999"))));
    }

    @Test
    void rejectsDuplicateIdentitiesEmptyInputsAndMixedSplitFields() {
        assertThatIllegalArgumentException().isThrownBy(() -> ExpenseAllocation.calculate("100", EQUAL,
                List.of(pay(A, "50"), pay(A, "50")), List.of(selected(B))));
        assertThatIllegalArgumentException().isThrownBy(() -> ExpenseAllocation.calculate("100", EQUAL,
                List.of(pay(A, "100")), List.of(selected(B), selected(B))));
        assertThatIllegalArgumentException().isThrownBy(() -> ExpenseAllocation.calculate("100", EQUAL,
                List.of(pay(A, "100")), List.of(exact(B, "100"))));
        assertThatIllegalArgumentException().isThrownBy(() -> ExpenseAllocation.calculate("100", EXACT,
                List.of(pay(A, "100")), List.of()));
    }

    @Test
    void keepsBigintAmountsExactAndRejectsOverflowOrNonIntegerAmounts() {
        String max = Long.toString(Long.MAX_VALUE);
        var allocation = ExpenseAllocation.calculate(max, PERCENTAGE, List.of(pay(A, max)),
                List.of(percentage(B, "50"), percentage(C, "50")));
        assertThat(allocation.shares().stream().mapToLong(ExpenseAllocation.Share::minor).sum()).isEqualTo(Long.MAX_VALUE);
        assertThatIllegalArgumentException().isThrownBy(() -> ExpenseAllocation.calculate(max, EQUAL,
                List.of(pay(A, max), pay(B, "1")), List.of(selected(C))));
        assertThatIllegalArgumentException().isThrownBy(() -> ExpenseAllocation.calculate("9223372036854775808", EQUAL,
                List.of(pay(A, max)), List.of(selected(C))));
        assertThatIllegalArgumentException().isThrownBy(() -> ExpenseAllocation.calculate("1.2", EQUAL,
                List.of(pay(A, "1")), List.of(selected(C))));
    }

    private static ExpenseAllocation.Payer pay(UUID id, String minor) {
        return new ExpenseAllocation.Payer(id, minor);
    }

    private static ExpenseAllocation.Split selected(UUID id) {
        return new ExpenseAllocation.Split(id, null, null);
    }

    private static ExpenseAllocation.Split exact(UUID id, String minor) {
        return new ExpenseAllocation.Split(id, minor, null);
    }

    private static ExpenseAllocation.Split percentage(UUID id, String percentage) {
        return new ExpenseAllocation.Split(id, null, percentage);
    }
}
