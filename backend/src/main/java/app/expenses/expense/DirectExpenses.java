package app.expenses.expense;

import static app.expenses.expense.ExpenseContract.*;

import java.nio.charset.StandardCharsets;
import java.util.Currency;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import app.expenses.collaboration.friends.FriendshipLedger;
import app.expenses.collaboration.friends.FriendshipLedger.Pair;
import app.expenses.fx.ExchangeQuote;
import app.expenses.fx.ExchangeQuotes;
import app.expenses.identity.AccountDirectory;
import app.expenses.identity.AccountDirectory.Person;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class DirectExpenses {
    private final FriendshipLedger friendship;
    private final AccountDirectory directory;
    private final ExpenseLedger ledger;
    private final ExpenseStore store;
    private final ExpenseCsvExport csv;
    private final JdbcClient jdbc;
    private final ExchangeQuotes quotes;
    private final TransactionTemplate transactions;

    DirectExpenses(FriendshipLedger friendship, AccountDirectory directory, ExpenseLedger ledger, ExpenseStore store,
            ExpenseCsvExport csv, JdbcClient jdbc, ExchangeQuotes quotes, TransactionTemplate transactions) {
        this.friendship = friendship;
        this.directory = directory;
        this.ledger = ledger;
        this.store = store;
        this.csv = csv;
        this.jdbc = jdbc;
        this.quotes = quotes;
        this.transactions = transactions;
    }

    @Transactional(readOnly = true)
    public List<BookSummary> books(UUID actor) {
        var rows = jdbc.sql("""
                select case when d.first_account_id = :actor then d.second_account_id else d.first_account_id end as friend_id,
                       d.base_currency,
                       exists (select from friend_requests f where least(f.sender_id, f.recipient_id) = d.first_account_id
                           and greatest(f.sender_id, f.recipient_id) = d.second_account_id
                           and f.status = 'ACCEPTED' and f.ended_at is null) as can_write
                from direct_contexts d where d.first_account_id = :actor or d.second_account_id = :actor
                order by friend_id
                """).param("actor", actor).query(BookRow.class).list();
        var names = directory.people(rows.stream().map(BookRow::friendId).toList());
        return rows.stream().map(row -> new BookSummary(names.get(row.friendId()), row.baseCurrency(), row.canWrite())).toList();
    }

    @Transactional(readOnly = true)
    public BookDetail book(UUID actor, UUID friend) {
        var access = access(actor, friend);
        var people = directory.people(List.of(actor, friend));
        return new BookDetail(people.get(friend), access.context() == null ? null : access.context().baseCurrency(),
                access.canWrite(), List.of(
                new Participant(participantId(access.pair(), actor), people.get(actor).displayName()),
                new Participant(participantId(access.pair(), friend), people.get(friend).displayName())));
    }

    @Transactional(readOnly = true)
    public Page list(UUID actor, UUID friend, String cursor) {
        var access = access(actor, friend);
        if (access.context() == null) {
            if (cursor != null) throw ExpenseProblem.invalid("There is no expense page for this context yet.");
            return new Page(List.of(), null);
        }
        return store.list(access.context().id(), actor, false, access.canWrite(), cursor);
    }

    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> exportCsv(UUID actor, UUID friend) {
        var access = access(actor, friend);
        if (access.context() == null) {
            return csv.empty("direct-expenses-" + friend);
        }
        return csv.export(access.context().id(), "direct-expenses-" + friend);
    }

    @Transactional(readOnly = true)
    public Detail detail(UUID actor, UUID friend, UUID expenseId) {
        var access = access(actor, friend);
        if (access.context() == null) throw ExpenseProblem.missing();
        return ledger.detail(access.context().id(), actor, expenseId, false, access.canWrite());
    }

    public ExchangeQuote.View reviewConversion(UUID actor, UUID friend, ExchangeQuotes.Request request) {
        var context = transactions.execute(status -> {
            var access = access(actor, friend);
            if (!access.canWrite()) throw ExpenseProblem.forbidden("Reconnect as friends to review conversions.");
            if (access.context() == null) {
                throw ExpenseProblem.conflict("direct-base-currency", "Record the first expense to set this ledger’s currency.");
            }
            return access.context();
        });
        return quotes.reviewDirect(context.id(), actor, context.baseCurrency(), request);
    }

    @Transactional
    public Detail create(UUID actor, UUID friend, UUID key, DirectCreate command) {
        var access = writeAccess(actor, friend);
        Context context = access.context();
        if (context == null) {
            context = initialize(access.pair(), requireCurrency(command.baseCurrency()));
        } else if (command.baseCurrency() != null && !context.baseCurrency().equals(command.baseCurrency())) {
            throw ExpenseProblem.conflict("direct-base-currency", "This direct context already has a different base currency.");
        }
        return ledger.create(scope(access.pair(), context), actor, key, command.expense());
    }

    @Transactional
    public Detail edit(UUID actor, UUID friend, UUID expenseId, UUID key, Edit command) {
        var access = writeAccess(actor, friend);
        if (access.context() == null) throw ExpenseProblem.missing();
        return ledger.edit(scope(access.pair(), access.context()), actor, expenseId, key, command);
    }

    private Access access(UUID actor, UUID friend) {
        var pair = pair(actor, friend);
        var context = jdbc.sql("""
                select id, base_currency from direct_contexts where first_account_id = :first and second_account_id = :second
                """).param("first", pair.first()).param("second", pair.second()).query(Context.class).optional().orElse(null);
        boolean active = friendship.active(pair);
        if (context == null && !active) throw ExpenseProblem.missing();
        return new Access(pair, context, active);
    }

    private Access writeAccess(UUID actor, UUID friend) {
        friendship.lock(pair(actor, friend));
        var access = access(actor, friend);
        if (!access.canWrite()) throw ExpenseProblem.forbidden("Reconnect as friends to record or edit direct expenses.");
        return access;
    }

    private Context initialize(Pair pair, String baseCurrency) {
        UUID context = UUID.randomUUID();
        jdbc.sql("""
                insert into direct_contexts (id, first_account_id, second_account_id, base_currency)
                values (:id, :first, :second, :currency)
                """).param("id", context).param("first", pair.first()).param("second", pair.second()).param("currency", baseCurrency).update();
        jdbc.sql("insert into expense_contexts (id, direct_context_id) values (:id, :id)").param("id", context).update();
        for (UUID account : List.of(pair.first(), pair.second())) {
            UUID participant = participantId(pair, account);
            jdbc.sql("insert into direct_participants (id, direct_context_id, account_id) values (:participant, :context, :account)")
                    .param("participant", participant).param("context", context).param("account", account).update();
        }
        jdbc.sql("""
                insert into expense_context_participants (context_id, participant_id, direct_context_id)
                select direct_context_id, id, direct_context_id from direct_participants where direct_context_id = :id
                """).param("id", context).update();
        return new Context(context, baseCurrency);
    }

    private static ExpenseLedger.Scope scope(Pair pair, Context context) {
        var ids = Set.of(participantId(pair, pair.first()), participantId(pair, pair.second()));
        return new ExpenseLedger.Scope(context.id(), context.baseCurrency(), false, false, ids);
    }

    private static Pair pair(UUID actor, UUID friend) {
        if (actor.equals(friend)) throw ExpenseProblem.missing();
        return Pair.of(actor, friend);
    }

    private static UUID participantId(Pair pair, UUID account) {
        // A draft can name both participants before its first successful expense creates the book.
        String name = "expense-direct-participant:" + pair.first() + ":" + pair.second() + ":" + account;
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.US_ASCII));
    }

    private static String requireCurrency(String currency) {
        if (currency == null) throw ExpenseProblem.invalid("Choose the base currency for the first direct expense.");
        try {
            if (Currency.getInstance(currency).getDefaultFractionDigits() < 0) {
                throw ExpenseProblem.invalid("Choose a currency with defined minor units.");
            }
        } catch (IllegalArgumentException error) {
            throw ExpenseProblem.invalid("Choose a valid ISO currency code.");
        }
        return currency;
    }

    record BookSummary(Person friend, String baseCurrency, boolean canWrite) {}
    record BookDetail(Person friend, String baseCurrency, boolean canWrite, List<Participant> participants) {}
    record Participant(UUID id, String displayName) {}
    private record BookRow(UUID friendId, String baseCurrency, boolean canWrite) {}
    private record Context(UUID id, String baseCurrency) {}
    private record Access(Pair pair, Context context, boolean canWrite) {}
}
