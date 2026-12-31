package app.expenses.expense;

import static app.expenses.expense.ExpenseContract.*;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;

import app.expenses.fx.ExchangeQuotes;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
class ExpenseLedger {
    private final ExpenseRepository expenses;
    private final ExpenseStore store;
    private final JsonMapper json;
    private final ExchangeQuotes quotes;

    ExpenseLedger(ExpenseRepository expenses, ExpenseStore store, JsonMapper json, ExchangeQuotes quotes) {
        this.expenses = expenses;
        this.store = store;
        this.json = json;
        this.quotes = quotes;
    }

    Detail create(Scope scope, UUID actor, UUID key, Draft draft) {
        return write(scope, actor, key, null, null, draft);
    }

    Detail edit(Scope scope, UUID actor, UUID expenseId, UUID key, Edit command) {
        return write(scope, actor, key, expenseId, command.expectedVersion(), command.expense());
    }

    private Detail write(Scope scope, UUID actor, UUID key, UUID expenseId, Long expectedVersion, Draft draft) {
        boolean creating = expenseId == null;
        Expense expense = creating ? new Expense(scope.id(), actor)
                : expenses.findByContextIdAndId(scope.id(), expenseId).orElseThrow(ExpenseProblem::missing);
        if (!scope.admin() && !actor.equals(expense.createdBy)) {
            throw ExpenseProblem.forbidden(scope.group() ? "Only the expense author or a group admin can edit this expense."
                    : "Only the author can edit this direct expense.");
        }

        Prepared prepared = prepare(draft);
        String operation = creating ? "CREATE" : "EDIT";
        String digest = fingerprint(new Fingerprint(expenseId, expectedVersion, scope.currency(), prepared));
        var existing = store.replay(scope.id(), actor, operation, key);
        if (existing.isPresent()) {
            var result = existing.get();
            if (!result.requestDigest().equals(digest)) {
                throw ExpenseProblem.conflict("idempotency-conflict", "This request key was already used for a different expense change.");
            }
            return store.detail(result, actor, scope.admin(), true);
        }
        if (!creating && !expense.version.equals(expectedVersion)) throw ExpenseProblem.stale();

        var previous = creating ? null : store.current(scope.id(), expense.id).orElseThrow(ExpenseProblem::missing);
        var conversion = quotes.book(scope.id(), actor, true, prepared.originalCurrency(), scope.currency(),
                prepared.date(), prepared.allocation().total(), prepared.exchangeQuoteId(),
                previous == null ? null : previous.exchangeQuoteId());
        if (expense.financiallyLocked) {
            requireUnchangedFinancials(scope, actor, expense, prepared);
        } else {
            var used = participants(prepared.allocation(), scope.eligible());
            if (scope.group()) store.registerGroupParticipants(scope.id(), used);
        }
        expense.currentRevisionId = UUID.randomUUID();
        expenses.saveAndFlush(expense);
        store.append(expense, actor, key, operation, digest, prepared, scope.currency(), conversion);
        return detail(scope.id(), actor, expense.id, scope.admin(), true);
    }

    private void requireUnchangedFinancials(Scope scope, UUID actor, Expense expense, Prepared prepared) {
        var saved = detail(scope.id(), actor, expense.id, scope.admin(), true);
        var oldPayers = saved.payers().stream().map(p -> new ExpenseAllocation.Paid(p.participantId(), Long.parseLong(p.amountMinor()))).toList();
        var oldShares = saved.participants().stream().map(p -> new ExpenseAllocation.Share(p.participantId(), Long.parseLong(p.amountMinor()),
                p.percentage() == null ? null : new BigDecimal(p.percentage()).stripTrailingZeros())).toList();
        if (!saved.expense().date().equals(prepared.date()) || saved.strategy() != prepared.strategy()
                || !saved.expense().currency().equals(prepared.originalCurrency() == null ? scope.currency() : prepared.originalCurrency())
                || !java.util.Objects.equals(saved.conversion() == null ? null : saved.conversion().id(), prepared.exchangeQuoteId())
                || Long.parseLong(saved.expense().amountMinor()) != prepared.allocation().total()
                || !oldPayers.equals(prepared.allocation().payers()) || !oldShares.equals(prepared.allocation().shares())) {
            throw ExpenseProblem.conflict("expense-financially-locked", "Only the description, category and notes can be changed on this expense.");
        }
    }

    Detail detail(UUID context, UUID actor, UUID expenseId, boolean admin, boolean canWrite) {
        return store.detail(store.current(context, expenseId).orElseThrow(ExpenseProblem::missing), actor, admin, canWrite);
    }

    private Prepared prepare(Draft draft) {
        String category = draft.categoryCode() == null ? "GENERAL" : draft.categoryCode();
        if (!store.hasCategory(category)) throw ExpenseProblem.invalid("Choose a valid expense category.");
        if (draft.date().getYear() < 1 || draft.date().getYear() > 9999) {
            throw ExpenseProblem.invalid("Enter a date with a four-digit year.");
        }
        var payers = draft.payers().stream().map(line -> new ExpenseAllocation.Payer(line.participantId(), line.amountMinor())).toList();
        var shares = draft.participants().stream().map(line -> new ExpenseAllocation.Split(line.participantId(),
                line.amountMinor(), line.percentage())).toList();
        try {
            var allocation = ExpenseAllocation.calculate(draft.amountMinor(), draft.strategy(), payers, shares);
            String notes = draft.notes() == null || draft.notes().isBlank() ? null : draft.notes().strip();
            return new Prepared(draft.description().strip(), draft.date(), category, notes, draft.strategy(), allocation, draft.originalCurrency(), draft.exchangeQuoteId());
        } catch (IllegalArgumentException error) {
            throw ExpenseProblem.invalid(error.getMessage());
        }
    }

    private static Set<UUID> participants(ExpenseAllocation.Allocation allocation, Set<UUID> eligible) {
        Set<UUID> used = new HashSet<>();
        allocation.payers().forEach(payer -> used.add(payer.participantId()));
        allocation.shares().forEach(share -> used.add(share.participantId()));
        if (!eligible.containsAll(used)) throw ExpenseProblem.invalid("Choose eligible payers and participants from this context.");
        return used;
    }

    private String fingerprint(Fingerprint input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(input)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }

    record Scope(UUID id, String currency, boolean group, boolean admin, Set<UUID> eligible) {}
    record Prepared(String description, LocalDate date, String category, String notes, ExpenseAllocation.Strategy strategy,
            ExpenseAllocation.Allocation allocation,
            @JsonInclude(JsonInclude.Include.NON_NULL) String originalCurrency,
            @JsonInclude(JsonInclude.Include.NON_NULL) UUID exchangeQuoteId) {}
    private record Fingerprint(UUID expenseId, Long expectedVersion, String currency, Prepared expense) {}
}
