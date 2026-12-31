package app.expenses.collaboration.groups;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import app.expenses.collaboration.CollaborationProblem;
import app.expenses.identity.AccountDirectory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Invitations {
    private final Groups groups;
    private final InvitationRepository invitations;
    private final GroupParticipantRepository participants;
    private final AccountDirectory directory;
    private final JdbcClient jdbc;
    private final Clock clock;

    Invitations(Groups groups, InvitationRepository invitations, GroupParticipantRepository participants,
            AccountDirectory directory, JdbcClient jdbc, Clock clock) {
        this.groups = groups;
        this.invitations = invitations;
        this.participants = participants;
        this.directory = directory;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public void invite(UUID actor, UUID groupId, UUID recipient) {
        Groups.requireOpen(groups.lockForMember(groupId, actor));
        if (!directory.exists(recipient)) {
            throw CollaborationProblem.missing();
        }
        if (participants.existsByGroupIdAndAccountIdAndDepartedAtIsNull(groupId, recipient)) {
            throw CollaborationProblem.conflict("already-member", "This account already belongs to the group.");
        }
        if (invitations.existsByGroupIdAndRecipientIdAndStatus(groupId, recipient, GroupInvitation.Status.PENDING)) {
            throw CollaborationProblem.conflict("invitation-exists", "This account already has a pending invitation.");
        }
        var invitation = invitations.save(new GroupInvitation(groupId, actor, recipient));
        groups.audit(groupId, actor, "INVITATION_SENT", invitation.id, null, null);
    }

    @Transactional(readOnly = true)
    public List<Sent> sent(UUID actor, UUID groupId) {
        groups.requireAdmin(groupId, actor);
        return jdbc.sql("""
                select i.id, coalesce(a.display_name, p.guest_name) as recipient_name
                from group_invitations i left join accounts a on a.id = i.recipient_id
                left join group_participants p on p.group_id = i.group_id and p.id = i.guest_id
                where i.group_id = :groupId and i.status = 'PENDING' and (i.expires_at is null or i.expires_at > :now)
                order by i.created_at desc, i.id
                """).param("groupId", groupId).param("now", clock.instant().atOffset(java.time.ZoneOffset.UTC))
                .query(Sent.class).list();
    }

    @Transactional(readOnly = true)
    public List<Received> received(UUID actor) {
        return jdbc.sql("""
                select i.id, g.name as group_name, a.display_name as inviter_name
                from group_invitations i join expense_groups g on g.id = i.group_id
                join accounts a on a.id = i.created_by
                where i.recipient_id = :actor and i.status = 'PENDING'
                  and g.archived_at is null
                  and (i.expires_at is null or i.expires_at > :now)
                order by i.created_at desc, i.id
                """).param("actor", actor).param("now", clock.instant().atOffset(java.time.ZoneOffset.UTC))
                .query(Received.class).list();
    }

    @Transactional
    public void respond(UUID actor, UUID invitationId, GroupInvitation.Status decision) {
        UUID groupId = invitations.groupForRecipient(invitationId, actor).orElseThrow(CollaborationProblem::missing);
        Groups.requireOpen(groups.lock(groupId));
        var invitation = invitations.findByIdAndRecipientId(invitationId, actor)
                .orElseThrow(CollaborationProblem::missing);
        if (invitation.status == decision) {
            return;
        }
        requirePending(invitation);
        if (decision == GroupInvitation.Status.ACCEPTED) {
            if (participants.existsByGroupIdAndAccountIdAndDepartedAtIsNull(groupId, actor)) {
                throw CollaborationProblem.conflict("already-member", "This account already belongs to the group.");
            }
            var member = participants.findByGroupIdAndAccountId(groupId, actor)
                    .orElseGet(() -> participants.save(new GroupParticipant(groupId, actor, GroupParticipant.Role.MEMBER)));
            member.departedAt = null;
            member.role = GroupParticipant.Role.MEMBER;
            groups.audit(groupId, actor, "MEMBER_JOINED", member.id, null, member.role);
        }
        resolve(invitation, actor, decision);
    }

    @Transactional
    public void revoke(UUID actor, UUID groupId, UUID invitationId) {
        Groups.requireOpen(groups.lockForMember(groupId, actor));
        groups.requireAdmin(groupId, actor);
        var invitation = invitations.findByGroupIdAndId(groupId, invitationId).orElseThrow(CollaborationProblem::missing);
        if (invitation.status == GroupInvitation.Status.REVOKED) {
            return;
        }
        requirePending(invitation);
        resolve(invitation, actor, GroupInvitation.Status.REVOKED);
    }

    private static void requirePending(GroupInvitation invitation) {
        if (invitation.status != GroupInvitation.Status.PENDING) {
            throw CollaborationProblem.conflict("invitation-closed", "This invitation is no longer pending.");
        }
    }

    void resolve(GroupInvitation invitation, UUID actor, GroupInvitation.Status decision) {
        invitation.status = decision;
        invitation.respondedAt = clock.instant();
        groups.audit(invitation.groupId, actor, "INVITATION_" + decision.name(), invitation.id, null, null);
    }

    record Sent(UUID id, String recipientName) {}
    record Received(UUID id, String groupName, String inviterName) {}
}

interface InvitationRepository extends JpaRepository<GroupInvitation, UUID> {
    boolean existsByGroupIdAndRecipientIdAndStatus(UUID groupId, UUID recipientId, GroupInvitation.Status status);
    Optional<GroupInvitation> findByIdAndRecipientId(UUID id, UUID recipient);
    Optional<GroupInvitation> findByGroupIdAndId(UUID groupId, UUID id);
    Optional<GroupInvitation> findByTokenDigest(byte[] tokenDigest);
    @Query("select i.groupId from GroupInvitation i where i.id = :id and i.recipientId = :recipient")
    Optional<UUID> groupForRecipient(UUID id, UUID recipient);
}
