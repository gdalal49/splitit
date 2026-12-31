package app.expenses.collaboration.groups;

import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import app.expenses.activity.ActivityOutbox;
import app.expenses.collaboration.CollaborationProblem;
import app.expenses.identity.AccountDirectory;
import app.expenses.finance.FinancialState;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

@Service
class Groups {
    private final GroupRepository groups;
    private final GroupParticipantRepository participants;
    private final AccountDirectory directory;
    private final JdbcClient jdbc;
    private final FinancialState financial;

    private final ActivityOutbox outbox;

    Groups(GroupRepository groups, GroupParticipantRepository participants, AccountDirectory directory, JdbcClient jdbc, ActivityOutbox outbox, FinancialState financial) {
        this.groups = groups;
        this.participants = participants;
        this.directory = directory;
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.financial = financial;
    }

    @Transactional
    public Summary create(UUID actor, String name, String currency) {
        try {
            if (Currency.getInstance(currency).getDefaultFractionDigits() < 0) {
                throw CollaborationProblem.invalid("Choose a currency with defined minor units.");
            }
        } catch (IllegalArgumentException error) {
            throw CollaborationProblem.invalid("Enter a valid ISO currency code.");
        }

        var group = groups.saveAndFlush(new ExpenseGroup(name.strip(), currency, actor));
        var member = participants.save(new GroupParticipant(group.id, actor, GroupParticipant.Role.ADMIN));
        audit(group.id, actor, "GROUP_CREATED", group.id, null, null);
        audit(group.id, actor, "MEMBER_JOINED", member.id, null, member.role);
        return summary(group, member);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<ListEntry> list(UUID actor) {
        var rows = jdbc.sql("""
                with visible as (
                    select g.id, g.name, g.base_currency, p.id as viewer_id, p.role,
                        g.archived_at is not null as archived, g.created_at
                    from expense_groups g join group_participants p on p.group_id = g.id
                    where p.account_id = :actor and p.departed_at is null
                ), members as (
                    select p.group_id, count(*) as member_count
                    from group_participants p join visible v on v.id = p.group_id
                    where p.departed_at is null group by p.group_id
                )
                select v.*, m.member_count from visible v join members m on m.group_id = v.id
                order by v.created_at desc, v.id
                """).param("actor", actor).query((row, index) -> new ListRow(
                new Summary(row.getObject("id", UUID.class), row.getString("name"), row.getString("base_currency"),
                        GroupParticipant.Role.valueOf(row.getString("role")), row.getBoolean("archived")),
                row.getObject("viewer_id", UUID.class), row.getLong("member_count"))).list();
        var positions = financial.groupPositions(rows.stream().collect(Collectors.toMap(
                row -> row.group().id(), ListRow::viewer)));
        return rows.stream().map(row -> {
            var group = row.group();
            var position = positions.get(group.id());
            return new ListEntry(group.id(), group.name(), group.baseCurrency(), group.role(), group.archived(),
                    row.memberCount(), Currency.getInstance(group.baseCurrency()).getDefaultFractionDigits(),
                    position.netAmountMinor(), position.settlementStatus());
        }).toList();
    }

    @Transactional(readOnly = true)
    public Detail detail(UUID actor, UUID groupId) {
        GroupParticipant viewer = requireMember(groupId, actor);
        ExpenseGroup group = groups.findById(groupId).orElseThrow(CollaborationProblem::missing);
        var members = participants.findByGroupIdOrderById(groupId);
        var people = directory.people(members.stream().map(member -> member.accountId).filter(Objects::nonNull).toList());
        var roster = members.stream().map(member -> new Participant(member.id,
                member.accountId == null ? member.guestName : people.get(member.accountId).displayName(), member.role,
                member.departedAt == null)).toList();
        return new Detail(summary(group, viewer), roster);
    }

    @Transactional
    public void role(UUID actor, UUID groupId, UUID participantId, GroupParticipant.Role role) {
        requireOpen(lockForMember(groupId, actor));
        requireAdmin(groupId, actor);
        GroupParticipant target = participants.findByGroupIdAndId(groupId, participantId)
                .orElseThrow(CollaborationProblem::missing);
        GroupParticipant.Role previous = target.role;
        if (previous == null || target.departedAt != null) {
            throw CollaborationProblem.conflict("guest-role", "Group roles are available to registered members.");
        }
        if (previous == role) {
            return;
        }
        if (previous == GroupParticipant.Role.ADMIN && participants.countByGroupIdAndRole(groupId, previous) <= 1) {
            throw CollaborationProblem.conflict("last-admin", "A group must keep at least one active admin.");
        }
        target.role = role;
        audit(groupId, actor, "ROLE_CHANGED", target.id, previous, role);
    }

    @Transactional
    public Participant addGuest(UUID actor, UUID groupId, String name) {
        requireOpen(lockForMember(groupId, actor));
        var guest = participants.save(GroupParticipant.guest(groupId, name.strip()));
        audit(groupId, actor, "GUEST_ADDED", guest.id, null, null);
        return new Participant(guest.id, guest.guestName, null, true);
    }

    ExpenseGroup lock(UUID groupId) {
        return groups.findForUpdate(groupId).orElseThrow(CollaborationProblem::missing);
    }

    ExpenseGroup lockForMember(UUID groupId, UUID actor) {
        if (!participants.existsByGroupIdAndAccountIdAndDepartedAtIsNull(groupId, actor)) {
            throw CollaborationProblem.missing();
        }
        return lock(groupId);
    }

    GroupParticipant requireMember(UUID groupId, UUID actor) {
        return participants.findByGroupIdAndAccountId(groupId, actor).filter(member -> member.departedAt == null)
                .orElseThrow(CollaborationProblem::missing);
    }

    void requireAdmin(UUID groupId, UUID actor) {
        if (requireMember(groupId, actor).role != GroupParticipant.Role.ADMIN) {
            throw CollaborationProblem.forbidden();
        }
    }

    static void requireOpen(ExpenseGroup group) {
        if (group.archivedAt != null) {
            throw CollaborationProblem.conflict("group-archived", "Restore the group before making changes to its ledger.");
        }
    }

    void audit(UUID groupId, UUID actor, String action, UUID subject, GroupParticipant.Role before,
            GroupParticipant.Role after) {
        UUID event = UUID.randomUUID();
        jdbc.sql("""
                insert into group_audit (id, group_id, actor_id, action, subject_id, previous_role, new_role)
                values (:id, :groupId, :actor, :action, :subject, :before, :after)
                """).param("id", event).param("groupId", groupId).param("actor", actor)
                .param("action", action).param("subject", subject).param("before", before == null ? null : before.name())
                .param("after", after == null ? null : after.name()).update();
        outbox.membership(event);
    }

    private static Summary summary(ExpenseGroup group, GroupParticipant member) {
        return new Summary(group.id, group.name, group.baseCurrency, member.role, group.archivedAt != null);
    }

    record Summary(UUID id, String name, String baseCurrency, GroupParticipant.Role role, boolean archived) {}
    private record ListRow(Summary group, UUID viewer, long memberCount) {}
    record ListEntry(UUID id, String name, String baseCurrency, GroupParticipant.Role role, boolean archived,
            long memberCount, int minorUnits, String netAmountMinor, FinancialState.SettlementStatus settlementStatus) {}
    record Participant(UUID id, String displayName, GroupParticipant.Role role, boolean active) {}
    record Detail(Summary group, List<Participant> participants) {}
}

interface GroupRepository extends JpaRepository<ExpenseGroup, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from ExpenseGroup g where g.id = :id")
    Optional<ExpenseGroup> findForUpdate(UUID id);
}

interface GroupParticipantRepository extends JpaRepository<GroupParticipant, UUID> {
    boolean existsByGroupIdAndAccountId(UUID groupId, UUID accountId);
    boolean existsByGroupIdAndAccountIdAndDepartedAtIsNull(UUID groupId, UUID accountId);
    Optional<GroupParticipant> findByGroupIdAndAccountId(UUID groupId, UUID accountId);
    Optional<GroupParticipant> findByGroupIdAndId(UUID groupId, UUID id);
    List<GroupParticipant> findByGroupIdOrderById(UUID groupId);
    @Query("select count(p) from GroupParticipant p where p.groupId = :groupId and p.role = :role and p.departedAt is null")
    long countByGroupIdAndRole(UUID groupId, GroupParticipant.Role role);
}
