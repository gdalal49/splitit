package app.expenses.expense;

import static app.expenses.expense.ExpenseContract.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import app.expenses.activity.ActivityOutbox;
import app.expenses.fx.ExchangeQuote;
import app.expenses.fx.ExchangeQuotes;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class ExpenseStore {
    private static final int PAGE_SIZE = 30;
    private static final String REVISION = """
            select r.id as revision_id, e.id as expense_id, e.created_by, r.version, r.description,
                   r.expense_date as date, r.category_code, r.notes, r.original_amount_minor, r.original_currency,
                   r.base_amount_minor, r.base_currency, r.split_strategy as strategy, r.request_digest, e.financially_locked, r.exchange_quote_id, r.context_id
            from expenses e join expense_revisions r on r.expense_id = e.id
            """;

    private final JdbcClient jdbc;

    private final ExchangeQuotes quotes;
    private final ActivityOutbox outbox;

    ExpenseStore(JdbcClient jdbc, ExchangeQuotes quotes, ActivityOutbox outbox) {
        this.jdbc = jdbc;
        this.quotes = quotes;
        this.outbox = outbox;
    }

    List<Category> categories() {
        return jdbc.sql("select code, label from expense_categories order by sort_order").query(Category.class).list();
    }

    boolean hasCategory(String category) {
        return jdbc.sql("select exists (select from expense_categories where code = :category)")
                .param("category", category).query(Boolean.class).single();
    }

    void registerGroupParticipants(UUID groupId, Set<UUID> used) {
        jdbc.sql("insert into expense_contexts (id, group_id) values (:id, :id) on conflict (id) do nothing")
                .param("id", groupId).update();
        jdbc.sql("""
                insert into expense_context_participants (context_id, participant_id, group_id)
                select :groupId, id, group_id from group_participants where group_id = :groupId and id in (:ids)
                on conflict (context_id, participant_id) do nothing
                """).param("groupId", groupId).param("ids", used).update();
    }

    Optional<Revision> replay(UUID contextId, UUID actor, String operation, UUID key) {
        return jdbc.sql(REVISION + """
                where e.context_id = :context and r.recorded_by = :actor and r.operation = :operation and r.write_key = :key
                """).param("context", contextId).param("actor", actor).param("operation", operation).param("key", key)
                .query(Revision.class).optional();
    }

    Optional<Revision> current(UUID contextId, UUID expenseId) {
        return jdbc.sql(REVISION + """
                where e.context_id = :context and e.id = :expense and r.id = e.current_revision_id
                """).param("context", contextId).param("expense", expenseId).query(Revision.class).optional();
    }

    Page list(UUID contextId, UUID actor, boolean admin, boolean canWrite, String cursorValue) {
        Cursor cursor = Cursor.parse(contextId, cursorValue);
        List<Revision> results = jdbc.sql(REVISION + """
                where e.context_id = :context and r.id = e.current_revision_id
                  and (cast(:date as date) is null or (r.expense_date, e.id) < (cast(:date as date), cast(:id as uuid)))
                order by r.expense_date desc, e.id desc limit :limit
                """).param("context", contextId).param("date", cursor == null ? null : cursor.date())
                .param("id", cursor == null ? null : cursor.expenseId()).param("limit", PAGE_SIZE + 1)
                .query(Revision.class).list();
        var page = results.stream().limit(PAGE_SIZE).map(row -> row.summary(actor, admin, canWrite)).toList();
        String next = results.size() > PAGE_SIZE ? Cursor.encode(contextId, results.get(PAGE_SIZE - 1)) : null;
        return new Page(page, next);
    }

    Detail detail(Revision revision, UUID actor, boolean admin, boolean canWrite) {
        var payers = jdbc.sql("""
                select participant_id, original_amount_minor, base_amount_minor from expense_payers
                where revision_id = :revision order by participant_id
                """).param("revision", revision.revisionId()).query((row, index) -> new Line(row.getObject(1, UUID.class),
                row.getString(2), row.getString(3), null)).list();
        var splits = jdbc.sql("""
                select participant_id, original_amount_minor, base_amount_minor, percentage from expense_splits
                where revision_id = :revision order by participant_id
                """).param("revision", revision.revisionId()).query((row, index) -> {
            BigDecimal percentage = row.getBigDecimal(4);
            return new Line(row.getObject(1, UUID.class), row.getString(2), row.getString(3),
                    percentage == null ? null : percentage.stripTrailingZeros().toPlainString());
        }).list();
        return new Detail(revision.summary(actor, admin, canWrite), revision.notes(), revision.strategy(), payers, splits,
                quotes.snapshot(revision.contextId(), revision.exchangeQuoteId()));
    }

    void append(Expense expense, UUID actor, UUID key, String operation, String digest,
            ExpenseLedger.Prepared prepared, String currency, ExchangeQuote conversion) {
        var basePayers = quotes.allocate(conversion, prepared.allocation().payers().stream()
                .collect(Collectors.toMap(ExpenseAllocation.Paid::participantId, ExpenseAllocation.Paid::minor)));
        var baseSplits = quotes.allocate(conversion, prepared.allocation().shares().stream()
                .collect(Collectors.toMap(ExpenseAllocation.Share::participantId, ExpenseAllocation.Share::minor)));
        jdbc.sql("""
                insert into expense_revisions (id, context_id, expense_id, version, description, expense_date,
                    category_code, notes, original_amount_minor, original_currency, base_amount_minor, base_currency,
                    split_strategy, recorded_by, operation, write_key, request_digest, exchange_quote_id)
                values (:revision, :context, :expense, :version, :description, :date, :category, :notes,
                    :amount, :originalCurrency, :baseAmount, :currency, :strategy, :actor, :operation, :key, :digest, :quote)
                """).param("revision", expense.currentRevisionId).param("context", expense.contextId)
                .param("expense", expense.id).param("version", expense.version).param("description", prepared.description())
                .param("date", prepared.date()).param("category", prepared.category()).param("notes", prepared.notes())
                .param("amount", prepared.allocation().total()).param("currency", currency)
                .param("originalCurrency", conversion == null ? currency : conversion.originalCurrency())
                .param("baseAmount", conversion == null ? prepared.allocation().total() : conversion.baseMinor())
                .param("quote", conversion == null ? null : conversion.id())
                .param("strategy", prepared.strategy().name()).param("actor", actor).param("operation", operation)
                .param("key", key).param("digest", digest).update();
        for (var payer : prepared.allocation().payers()) {
            jdbc.sql("""
                    insert into expense_payers (context_id, revision_id, participant_id, original_amount_minor, base_amount_minor)
                    values (:context, :revision, :participant, :amount, :baseAmount)
                    """).param("context", expense.contextId).param("revision", expense.currentRevisionId)
                    .param("participant", payer.participantId()).param("amount", payer.minor())
                    .param("baseAmount", basePayers.get(payer.participantId())).update();
        }
        for (var split : prepared.allocation().shares()) {
            jdbc.sql("""
                    insert into expense_splits (context_id, revision_id, participant_id, original_amount_minor, base_amount_minor, percentage)
                    values (:context, :revision, :participant, :amount, :baseAmount, :percentage)
                    """).param("context", expense.contextId).param("revision", expense.currentRevisionId)
                    .param("participant", split.participantId()).param("amount", split.minor())
                    .param("baseAmount", baseSplits.get(split.participantId())).param("percentage", split.percentage()).update();
        }
        outbox.expense(expense.currentRevisionId, actor);
    }

    record Revision(UUID revisionId, UUID expenseId, UUID createdBy, long version, String description, LocalDate date,
            String categoryCode, String notes, long originalAmountMinor, String originalCurrency, long baseAmountMinor,
            String baseCurrency, ExpenseAllocation.Strategy strategy, String requestDigest, boolean financiallyLocked, UUID exchangeQuoteId, UUID contextId) {
        Summary summary(UUID actor, boolean admin, boolean canWrite) {
            return new Summary(expenseId, version, description, date, categoryCode, Long.toString(originalAmountMinor),
                    originalCurrency, Long.toString(baseAmountMinor), baseCurrency, canWrite && (admin || createdBy.equals(actor)),
                    financiallyLocked);
        }
    }

    private record Cursor(LocalDate date, UUID expenseId) {
        static Cursor parse(UUID context, String value) {
            if (value == null) return null;
            try {
                if (value.length() > 120) throw new IllegalArgumentException();
                String decoded = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.US_ASCII);
                String[] parts = decoded.split(":", -1);
                if (parts.length != 3 || !context.toString().equals(parts[0])) throw new IllegalArgumentException();
                return new Cursor(LocalDate.parse(parts[1]), UUID.fromString(parts[2]));
            } catch (IllegalArgumentException | java.time.DateTimeException error) {
                throw ExpenseProblem.invalid("The expense page cursor is invalid for this context.");
            }
        }

        static String encode(UUID context, Revision row) {
            String value = context + ":" + row.date() + ":" + row.expenseId();
            return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.US_ASCII));
        }
    }
}
