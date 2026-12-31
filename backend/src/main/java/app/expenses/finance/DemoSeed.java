package app.expenses.finance;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Configuration(proxyBeanMethods = false)
@Profile("local & demo & !production")
class DemoSeedConfiguration {
    @Bean
    ApplicationRunner seedLocalDemo(DemoSeed demo) { return arguments -> demo.seed(); }
}

@Service
@Profile("local & demo & !production")
class DemoSeed {
    private static final LocalDate DAY = LocalDate.of(2025, 1, 15);
    private final JdbcClient jdbc;
    private final Settlements payments;

    DemoSeed(JdbcClient jdbc, Settlements payments) {
        this.jdbc = jdbc;
        this.payments = payments;
    }

    @Transactional
    public void seed() {
        if (!jdbc.sql("select current_database() = 'splitit_demo'").query(Boolean.class).single()) {
            throw new IllegalStateException("The local demo profile requires the splitit_demo database.");
        }
        jdbc.sql("""
                create table if not exists demo_account_slots (
                    slot text primary key check (slot in ('A','B','C')),
                    dummy_id uuid not null unique references accounts(id),
                    linked_id uuid unique references accounts(id)
                )
                """).update();
        for (String slot : List.of("A", "B", "C")) {
            jdbc.sql("insert into accounts (id,display_name) values (:id,:name) on conflict (id) do nothing")
                    .param("id", account(slot)).param("name", "Demo participant " + slot).update();
            jdbc.sql("insert into demo_account_slots (slot,dummy_id) values (:slot,:id) on conflict (slot) do nothing")
                    .param("slot", slot).param("id", account(slot)).update();
        }

        group("pending", "Pending confirmation", "A", "B");
        expense("pending", "Ticket", "A", "B");
        payment("pending", "A", "B", 4000, false, Settlements.Kind.REPORT, "A", false);

        group("partial", "Partial payment", "A", "B");
        expense("partial", "Lunch", "A", "B");
        payment("partial", "A", "B", 4000, false, Settlements.Kind.RECEIPT, "B", false);

        group("rejected", "Rejected payment", "A", "B");
        expense("rejected", "Hotel share", "A", "B");
        payment("rejected", "A", "B", 2500, false, Settlements.Kind.REPORT, "A", true);

        group("simplified", "Simplified settlement", "A", "B", "C");
        expense("simplified", "A’s train fare", "A", "B");
        expense("simplified", "B’s museum ticket", "B", "C");
        payment("simplified", "A", "C", 6000, true, Settlements.Kind.RECEIPT, "C", false);

        group("blocked", "Blocked from leaving", "A", "B", "C");
        expense("blocked", "A’s ticket", "A", "B");
        expense("blocked", "B’s ticket", "B", "C");

        group("currency", "Multi-currency trip", "A", "B");
        foreignExpense();

        group("notifications", "Notifications", "A", "B");
        expense("notifications", "Museum passes", "A", "B");

        group("guest", "Guest receipt", "A", "B", "Mina", "Ravi");
        expense("guest", "Meal covered by Mina", "A", "Mina");
        payment("guest", "A", "Mina", 4000, false, Settlements.Kind.REPORT, "A", false);
    }

    private void group(String slug, String label, String... people) {
        UUID group = id(slug);
        jdbc.sql("insert into expense_groups (id,name,base_currency,created_by) values (:group,:name,'INR',:author) on conflict (id) do nothing")
                .param("group", group).param("name", "Demo · " + label).param("author", account("A")).update();
        jdbc.sql("insert into expense_contexts (id,group_id) values (:group,:group) on conflict (id) do nothing").param("group", group).update();
        for (String person : people) {
            boolean guest = person.length() > 1;
            UUID participant = participant(slug, person);
            jdbc.sql("""
                    insert into group_participants (id,group_id,account_id,role,guest_name)
                    values (:id,:group,:account,:role,:guest) on conflict (id) do nothing
                    """).param("id", participant).param("group", group).param("account", guest ? null : currentAccount(person))
                    .param("role", guest ? null : person.equals("A") ? "ADMIN" : "MEMBER").param("guest", guest ? person : null).update();
            jdbc.sql("""
                    insert into expense_context_participants (context_id,participant_id,group_id)
                    values (:group,:participant,:group) on conflict do nothing
                    """).param("group", group).param("participant", participant).update();
        }
    }

    private UUID currentAccount(String slot) {
        return jdbc.sql("select coalesce(linked_id,dummy_id) from demo_account_slots where slot = :slot")
                .param("slot", slot).query(UUID.class).single();
    }

    private void foreignExpense() {
        UUID group = id("currency");
        UUID quote = id("currency:sample-quote");
        jdbc.sql("""
                insert into exchange_quotes (id,context_id,actor_id,transaction_date,original_currency,base_currency,
                    original_minor,base_minor,method,rate,cached,expires_at)
                values (:quote,:group,:actor,:date,'USD','INR',1000,86000,'CUSTOM',86,false,current_timestamp)
                on conflict (id) do nothing
                """).param("quote", quote).param("group", group).param("actor", account("A")).param("date", DAY).update();
        expense("currency", "USD museum tickets", "A", "B", 1000, "USD", 86000, quote);
    }

    private void expense(String slug, String description, String debtor, String creditor) {
        expense(slug, description, debtor, creditor, 10000, "INR", 10000, null);
    }

    private void expense(String slug, String description, String debtor, String creditor,
            long original, String currency, long base, UUID quote) {
        UUID group = id(slug);
        UUID expense = id(slug + ":expense:" + debtor + creditor);
        UUID revision = id(expense + ":revision");
        int inserted = jdbc.sql("""
                insert into expenses (id,context_id,created_by,current_revision_id)
                values (:expense,:group,:author,:revision) on conflict (id) do nothing
                """).param("expense", expense).param("group", group).param("author", account("A")).param("revision", revision).update();
        if (inserted == 0) return;
        jdbc.sql("""
                insert into expense_revisions (id,context_id,expense_id,version,description,expense_date,category_code,
                    original_amount_minor,original_currency,base_amount_minor,base_currency,split_strategy,recorded_by,operation,write_key,request_digest,exchange_quote_id)
                values (:revision,:group,:expense,0,:description,:date,'GENERAL',:original,:currency,:base,'INR','EQUAL',:actor,'CREATE',:key,:digest,:quote)
                """).param("revision", revision).param("group", group).param("expense", expense).param("description", description)
                .param("date", DAY).param("actor", account("A")).param("key", id(expense + ":key")).param("digest", "0".repeat(64))
                .param("original", original).param("currency", currency).param("base", base).param("quote", quote).update();
        jdbc.sql("""
                insert into expense_payers (context_id,revision_id,participant_id,original_amount_minor,base_amount_minor)
                values (:group,:revision,:person,:original,:base)
                """).param("group", group).param("revision", revision).param("person", participant(slug, creditor))
                .param("original", original).param("base", base).update();
        jdbc.sql("""
                insert into expense_splits (context_id,revision_id,participant_id,original_amount_minor,base_amount_minor)
                values (:group,:revision,:person,:original,:base)
                """).param("group", group).param("revision", revision).param("person", participant(slug, debtor))
                .param("original", original).param("base", base).update();
    }

    private void payment(String slug, String payer, String recipient, int amount, boolean suggested,
            Settlements.Kind kind, String actor, boolean reject) {
        UUID group = id(slug);
        UUID key = id(slug + ":payment");
        if (jdbc.sql("select exists (select from settlements where context_id = :group and write_key = :key)")
                .param("group", group).param("key", key).query(Boolean.class).single()) return;
        var report = new Settlements.Report(participant(slug, payer), participant(slug, recipient), Integer.toString(amount),
                DAY, "Bank transfer", suggested, kind);
        var result = payments.record(account(actor), group, true, key, report);
        if (reject) payments.decide(account(recipient), group, true, result.id(), Settlements.Decision.REJECT);
    }

    private static UUID participant(String group, String person) { return id(group + ":" + person); }
    private static UUID account(String slot) { return id("account:" + slot); }
    private static UUID id(String value) { return UUID.nameUUIDFromBytes(("splitit-local-demo:" + value).getBytes(StandardCharsets.UTF_8)); }
}
