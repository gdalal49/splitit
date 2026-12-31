package app.expenses.collaboration.groups;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import app.expenses.collaboration.CollaborationProblem;
import app.expenses.finance.FinancialState;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class GroupLifecycle {
    private final Groups groups;
    private final GroupRepository records;
    private final GroupParticipantRepository participants;
    private final FinancialState financial;
    private final JdbcClient jdbc;
    private final Clock clock;

    GroupLifecycle(Groups groups, GroupRepository records, GroupParticipantRepository participants,
            FinancialState financial, JdbcClient jdbc, Clock clock) {
        this.groups = groups;
        this.records = records;
        this.participants = participants;
        this.financial = financial;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Eligibility eligibility(UUID group, UUID actor) {
        var member = groups.requireMember(group, actor);
        var record = records.findById(group).orElseThrow(CollaborationProblem::missing);
        boolean admin = member.role == GroupParticipant.Role.ADMIN;
        if (record.archivedAt != null) return new Eligibility(List.of("The group is archived."), List.of(), admin);
        return new Eligibility(departureBlockers(group, member), admin ? financial.blockers(group, null) : List.of(), false);
    }

    @Transactional
    public void leave(UUID group, UUID actor) {
        Groups.requireOpen(groups.lockForMember(group, actor));
        depart(group, actor, groups.requireMember(group, actor), "MEMBER_LEFT");
    }

    @Transactional
    public void remove(UUID group, UUID actor, UUID target) {
        Groups.requireOpen(groups.lockForMember(group, actor));
        groups.requireAdmin(group, actor);
        var member = participants.findByGroupIdAndId(group, target).filter(p -> p.departedAt == null)
                .orElseThrow(CollaborationProblem::missing);
        depart(group, actor, member, "MEMBER_REMOVED");
    }

    @Transactional
    public void archive(UUID group, UUID actor, boolean archived) {
        var record = groups.lockForMember(group, actor);
        groups.requireAdmin(group, actor);
        if (archived == (record.archivedAt != null)) return;
        if (archived) requireClear(financial.blockers(group, null), "archive-blocked");
        record.archivedAt = archived ? clock.instant() : null;
        groups.audit(group, actor, archived ? "GROUP_ARCHIVED" : "GROUP_RESTORED", group, null, null);
    }

    private void depart(UUID group, UUID actor, GroupParticipant member, String event) {
        requireClear(departureBlockers(group, member), "departure-blocked");
        jdbc.sql("""
                update expenses e set financially_locked = true where e.context_id = :group and not e.financially_locked
                    and (exists (select from expense_payers p where p.revision_id = e.current_revision_id and p.participant_id = :person)
                    or exists (select from expense_splits s where s.revision_id = e.current_revision_id and s.participant_id = :person))
                """).param("group", group).param("person", member.id).update();
        member.departedAt = clock.instant();
        groups.audit(group, actor, event, member.id, member.role, null);
    }

    private List<String> departureBlockers(UUID group, GroupParticipant member) {
        var reasons = new ArrayList<>(financial.blockers(group, member.id));
        if (member.role == GroupParticipant.Role.ADMIN && participants.countByGroupIdAndRole(group, member.role) <= 1) {
            reasons.add("The group must retain an active admin.");
        }
        return reasons;
    }

    private static void requireClear(List<String> reasons, String code) {
        if (!reasons.isEmpty()) throw CollaborationProblem.conflict(code, String.join(" ", reasons));
    }

    record Eligibility(List<String> leaveBlockers, List<String> archiveBlockers, boolean canRestore) {}
}
