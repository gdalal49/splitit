package app.expenses.expense;

import static app.expenses.expense.ExpenseContract.*;

import java.util.Comparator;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

import app.expenses.identity.CurrentAccount;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class GroupExpensesController {
    private final GroupExpenses expenses;
    private final ExpenseStore store;

    GroupExpensesController(GroupExpenses expenses, ExpenseStore store) {
        this.expenses = expenses;
        this.store = store;
    }

    @GetMapping("/expense-categories")
    List<Category> categories() {
        return store.categories();
    }

    @GetMapping("/expense-currencies")
    List<CurrencyScale> currencies() {
        return Currency.getAvailableCurrencies().stream().filter(currency -> currency.getDefaultFractionDigits() >= 0)
                .sorted(Comparator.comparing(Currency::getCurrencyCode))
                .map(currency -> new CurrencyScale(currency.getCurrencyCode(), currency.getDefaultFractionDigits())).toList();
    }

    @GetMapping("/groups/{groupId}/expenses")
    Page list(@CurrentAccount UUID actor, @PathVariable UUID groupId, @RequestParam(required = false) String cursor) {
        return expenses.list(groupId, actor, cursor);
    }

    @GetMapping(value = "/groups/{groupId}/expenses/export.csv", produces = "text/csv")
    ResponseEntity<byte[]> exportCsv(@CurrentAccount UUID actor, @PathVariable UUID groupId) {
        return expenses.exportCsv(groupId, actor);
    }

    @PostMapping("/groups/{groupId}/expenses")
    @ResponseStatus(HttpStatus.CREATED)
    Detail create(@CurrentAccount UUID actor, @PathVariable UUID groupId, @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody Draft body) {
        return expenses.create(groupId, actor, key, body);
    }

    @GetMapping("/groups/{groupId}/expenses/{expenseId}")
    Detail detail(@CurrentAccount UUID actor, @PathVariable UUID groupId, @PathVariable UUID expenseId) {
        return expenses.detail(groupId, actor, expenseId);
    }

    @PatchMapping("/groups/{groupId}/expenses/{expenseId}")
    Detail edit(@CurrentAccount UUID actor, @PathVariable UUID groupId, @PathVariable UUID expenseId,
            @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody Edit body) {
        return expenses.edit(groupId, actor, expenseId, key, body);
    }
}
