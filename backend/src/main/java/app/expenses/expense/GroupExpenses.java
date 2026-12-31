package app.expenses.expense;

import static app.expenses.expense.ExpenseContract.*;

import java.util.UUID;

import app.expenses.collaboration.groups.GroupLedger;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class GroupExpenses {
    private final GroupLedger groups;
    private final ExpenseLedger ledger;
    private final ExpenseStore store;
    private final ExpenseCsvExport csv;

    GroupExpenses(GroupLedger groups, ExpenseLedger ledger, ExpenseStore store, ExpenseCsvExport csv) {
        this.groups = groups;
        this.ledger = ledger;
        this.store = store;
        this.csv = csv;
    }

    @Transactional(readOnly = true)
    public Page list(UUID group, UUID actor, String cursor) {
        var access = groups.read(group, actor);
        return store.list(group, actor, access.admin(), !access.archived(), cursor);
    }

    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> exportCsv(UUID group, UUID actor) {
        groups.read(group, actor);
        return csv.export(group, "group-expenses-" + group);
    }

    @Transactional(readOnly = true)
    public Detail detail(UUID group, UUID actor, UUID expenseId) {
        var access = groups.read(group, actor);
        return ledger.detail(group, actor, expenseId, access.admin(), !access.archived());
    }

    @Transactional
    public Detail create(UUID group, UUID actor, UUID key, Draft draft) {
        return ledger.create(scope(group, actor), actor, key, draft);
    }

    @Transactional
    public Detail edit(UUID group, UUID actor, UUID expenseId, UUID key, Edit edit) {
        return ledger.edit(scope(group, actor), actor, expenseId, key, edit);
    }

    private ExpenseLedger.Scope scope(UUID group, UUID actor) {
        var access = groups.lockForWrite(group, actor);
        return new ExpenseLedger.Scope(group, access.currency(), true, access.admin(), groups.participantIds(group));
    }
}
