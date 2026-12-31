package app.expenses.collaboration.groups;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import app.expenses.collaboration.CollaborationProblem;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GroupLedger {
    private final Groups groups;
    private final GroupRepository groupRecords;
    private final GroupParticipantRepository participants;
    private final JdbcClient jdbc;

    GroupLedger(Groups groups, GroupRepository groupRecords, GroupParticipantRepository participants, JdbcClient jdbc) {
        this.groups = groups;
        this.groupRecords = groupRecords;
        this.participants = participants;
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Access read(UUID groupId, UUID actor) {
        var member = groups.requireMember(groupId, actor);
        var group = groupRecords.findById(groupId).orElseThrow(CollaborationProblem::missing);
        return access(group, member);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Access lockForWrite(UUID groupId, UUID actor) {
        var group = groups.lockForMember(groupId, actor);
        var member = groups.requireMember(groupId, actor);
        Groups.requireOpen(group);
        return access(group, member);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Set<UUID> participantIds(UUID groupId) {
        return participants.findByGroupIdOrderById(groupId).stream().filter(participant -> participant.departedAt == null)
                .map(participant -> participant.id)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void changeMode(UUID groupId, UUID actor, boolean simplified) {
        var group = groups.lockForMember(groupId, actor);
        groups.requireAdmin(groupId, actor);
        Groups.requireOpen(group);
        if (group.simplified != simplified) {
            group.simplified = simplified;
            group.modeVersion++;
            groups.audit(groupId, actor, simplified ? "SIMPLIFICATION_ENABLED" : "SIMPLIFICATION_DISABLED", groupId, null, null);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForGuestWrite(UUID groupId) {
        Groups.requireOpen(groups.lock(groupId));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<Person> roster(UUID groupId) {
        return jdbc.sql("""
                select p.id, p.account_id, coalesce(a.display_name,p.guest_name) as display_name,
                       p.departed_at is null as active
                from group_participants p left join accounts a on a.id = p.account_id
                where p.group_id = :group order by p.id
                """).param("group", groupId).query(Person.class).list();
    }

    private static Access access(ExpenseGroup group, GroupParticipant member) {
        return new Access(group.baseCurrency, member.role == GroupParticipant.Role.ADMIN, member.id,
                group.simplified, group.modeVersion, group.archivedAt != null);
    }

    public record Person(UUID id, UUID accountId, String displayName, boolean active) {}
    public record Access(String currency, boolean admin, UUID participantId, boolean simplified, long modeVersion, boolean archived) {}
}
