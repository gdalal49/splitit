package app.expenses.expense;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import app.expenses.fx.ExchangeQuote;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

final class ExpenseContract {
    private ExpenseContract() {}

    record Draft(@NotBlank @Size(max = 160) String description, @NotNull LocalDate date,
            @NotBlank @Pattern(regexp = "[0-9]{1,19}") String amountMinor,
            @Size(max = 32) String categoryCode, @Size(max = 2000) String notes,
            @NotNull ExpenseAllocation.Strategy strategy,
            @NotEmpty List<@NotNull @Valid Payer> payers,
            @NotEmpty List<@NotNull @Valid Split> participants,
            @Pattern(regexp = "[A-Z]{3}") String originalCurrency, UUID exchangeQuoteId) {}

    record Payer(@NotNull UUID participantId, @NotBlank @Pattern(regexp = "[0-9]{1,19}") String amountMinor) {}

    record Split(@NotNull UUID participantId, @Pattern(regexp = "[0-9]{1,19}") String amountMinor,
            @Pattern(regexp = "[0-9]{1,3}(?:\\.[0-9]{1,6})?") String percentage) {}

    record Edit(@NotNull @PositiveOrZero Long expectedVersion, @NotNull @Valid Draft expense) {}
    record DirectCreate(@Pattern(regexp = "[A-Z]{3}") String baseCurrency, @NotNull @Valid Draft expense) {}

    record Category(String code, String label) {}
    record CurrencyScale(String code, int minorUnits) {}
    record Line(UUID participantId, String amountMinor, String baseAmountMinor, String percentage) {}
    record Summary(UUID id, long version, String description, LocalDate date, String categoryCode,
            String amountMinor, String currency, String baseAmountMinor, String baseCurrency, boolean canEdit,
            boolean financiallyLocked) {}
    record Detail(Summary expense, String notes, ExpenseAllocation.Strategy strategy, List<Line> payers,
            List<Line> participants, ExchangeQuote.View conversion) {}
    record Page(List<Summary> expenses, String nextCursor) {}
}
