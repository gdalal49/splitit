package app.expenses.finance;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import app.expenses.collaboration.friends.FriendshipLedger;
import app.expenses.collaboration.friends.FriendshipLedger.Pair;
import app.expenses.collaboration.groups.GroupLedger;
import app.expenses.collaboration.groups.GroupLedger.Person;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class FinanceContexts {
    private final GroupLedger groups;
    private final FriendshipLedger friendships;
    private final JdbcClient jdbc;

    FinanceContexts(GroupLedger groups, FriendshipLedger friendships, JdbcClient jdbc) {
        this.groups = groups;
        this.friendships = friendships;
        this.jdbc = jdbc;
    }

    Scope group(UUID actor, UUID group, boolean write) {
        var access = write ? groups.lockForWrite(group, actor) : groups.read(group, actor);
        return new Scope(group, true, access.currency(), !access.archived(), access.admin(), access.participantId(),
                access.simplified(), access.modeVersion(), groups.roster(group));
    }

    Scope direct(UUID actor, UUID friend, boolean write) {
        if (actor.equals(friend)) throw FinanceProblem.missing();
        var pair = Pair.of(actor, friend);
        if (write) friendships.lock(pair);
        boolean active = friendships.active(pair);
        var ledger = jdbc.sql("""
                select id, base_currency as currency from direct_contexts
                where first_account_id = :first and second_account_id = :second
                """).param("first", pair.first()).param("second", pair.second()).query(Book.class).optional()
                .orElseThrow(FinanceProblem::missing);
        if (write && !active) throw FinanceProblem.denied();
        var people = jdbc.sql("""
                select p.id, a.id as account_id, a.display_name, true as active
                from direct_participants p join accounts a on a.id = p.account_id
                where p.direct_context_id = :context order by p.id
                """).param("context", ledger.id()).query(Person.class).list();
        UUID participant = people.stream().filter(person -> actor.equals(person.accountId())).findFirst().orElseThrow().id();
        return new Scope(ledger.id(), false, ledger.currency(), active, false, participant, false, 0, people);
    }

    void registerGroupPeople(Scope scope, List<UUID> people) {
        if (!scope.group()) return;
        jdbc.sql("""
                insert into expense_context_participants (context_id, participant_id, group_id)
                select :context, id, group_id from group_participants where group_id = :context and id in (:ids)
                on conflict do nothing
                """).param("context", scope.id()).param("ids", people).update();
    }

    void mode(UUID group, UUID actor, boolean simplified) { groups.changeMode(group, actor, simplified); }

    void lockGuest(UUID context) { groups.lockForGuestWrite(context); }

    Scope guest(UUID group) {
        var book = jdbc.sql("""
                select base_currency as currency, simplified, mode_version, archived_at is null as writable
                from expense_groups where id = :id
                """).param("id", group).query(GuestBook.class).optional().orElseThrow(FinanceProblem::missing);
        return new Scope(group, true, book.currency(), book.writable(), false, null,
                book.simplified(), book.modeVersion(), groups.roster(group));
    }

    record Scope(UUID id, boolean group, String currency, boolean writable, boolean admin, UUID actorParticipant,
            boolean simplified, long modeVersion, List<Person> people) {
        Optional<Person> find(UUID id) { return people.stream().filter(person -> person.id().equals(id)).findFirst(); }

        Person active(UUID id) { return find(id).filter(Person::active).orElseThrow(FinanceProblem::denied); }
    }

    private record Book(UUID id, String currency) {}
    private record GuestBook(String currency, boolean simplified, long modeVersion, boolean writable) {}
}
