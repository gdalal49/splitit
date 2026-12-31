package app.expenses.expense;

import static app.expenses.expense.ExpenseContract.*;

import java.util.List;
import java.util.UUID;

import app.expenses.fx.ExchangeQuote;
import app.expenses.fx.ExchangeQuotes;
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
@RequestMapping("/api/v1/direct-contexts")
class DirectExpensesController {
    private final DirectExpenses expenses;

    DirectExpensesController(DirectExpenses expenses) {
        this.expenses = expenses;
    }

    @GetMapping
    List<DirectExpenses.BookSummary> books(@CurrentAccount UUID actor) {
        return expenses.books(actor);
    }

    @GetMapping("/{friendId}")
    DirectExpenses.BookDetail book(@CurrentAccount UUID actor, @PathVariable UUID friendId) {
        return expenses.book(actor, friendId);
    }

    @PostMapping("/{friendId}/exchange-quotes")
    ExchangeQuote.View reviewConversion(@CurrentAccount UUID actor, @PathVariable UUID friendId,
            @Valid @RequestBody ExchangeQuotes.Request request) {
        return expenses.reviewConversion(actor, friendId, request);
    }

    @GetMapping("/{friendId}/expenses")
    Page list(@CurrentAccount UUID actor, @PathVariable UUID friendId, @RequestParam(required = false) String cursor) {
        return expenses.list(actor, friendId, cursor);
    }

    @GetMapping(value = "/{friendId}/expenses/export.csv", produces = "text/csv")
    ResponseEntity<byte[]> exportCsv(@CurrentAccount UUID actor, @PathVariable UUID friendId) {
        return expenses.exportCsv(actor, friendId);
    }

    @PostMapping("/{friendId}/expenses")
    @ResponseStatus(HttpStatus.CREATED)
    Detail create(@CurrentAccount UUID actor, @PathVariable UUID friendId, @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody DirectCreate body) {
        return expenses.create(actor, friendId, key, body);
    }

    @GetMapping("/{friendId}/expenses/{expenseId}")
    Detail detail(@CurrentAccount UUID actor, @PathVariable UUID friendId, @PathVariable UUID expenseId) {
        return expenses.detail(actor, friendId, expenseId);
    }

    @PatchMapping("/{friendId}/expenses/{expenseId}")
    Detail edit(@CurrentAccount UUID actor, @PathVariable UUID friendId, @PathVariable UUID expenseId,
            @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody Edit body) {
        return expenses.edit(actor, friendId, expenseId, key, body);
    }
}
