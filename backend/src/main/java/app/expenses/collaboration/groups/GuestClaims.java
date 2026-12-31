package app.expenses.collaboration.groups;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import app.expenses.collaboration.CollaborationProblem;
import app.expenses.identity.AccountDirectory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class GuestClaims {
    private static final Duration LIFETIME = Duration.ofDays(7);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Groups groups;
    private final Invitations invitations;
    private final InvitationRepository records;
    private final GroupParticipantRepository participants;
    private final AccountDirectory directory;
    private final JdbcClient jdbc;
    private final Clock clock;

    GuestClaims(Groups groups, Invitations invitations, InvitationRepository records, GroupParticipantRepository participants,
            AccountDirectory directory, JdbcClient jdbc, Clock clock) {
        this.groups = groups;
        this.invitations = invitations;
        this.records = records;
        this.participants = participants;
        this.directory = directory;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public Issued issue(UUID actor, UUID groupId, UUID guestId, String email) {
        String cleanEmail = email.strip();
        Groups.requireOpen(groups.lockForMember(groupId, actor));
        groups.requireAdmin(groupId, actor);
        var guest = participants.findByGroupIdAndId(groupId, guestId).orElseThrow(CollaborationProblem::missing);
        if (guest.accountId != null || guest.departedAt != null) {
            throw CollaborationProblem.conflict("guest-already-linked", "This participant already has an account.");
        }

        var now = clock.instant();
        jdbc.sql("""
                update group_invitations set status = 'EXPIRED', responded_at = :now, version = version + 1
                where group_id = :groupId and status = 'PENDING' and expires_at <= :now
                """).param("now", now.atOffset(ZoneOffset.UTC)).param("groupId", groupId).update();
        boolean pending = jdbc.sql("""
                select exists (select from group_invitations where group_id = :groupId and status = 'PENDING'
                    and (guest_id = :guestId or lower(recipient_email collate "C") = lower(cast(:email as text) collate "C")))
                """).param("groupId", groupId).param("guestId", guestId).param("email", cleanEmail).query(Boolean.class).single();
        if (pending) {
            throw CollaborationProblem.conflict("guest-claim-exists", "Revoke the pending claim before issuing another link.");
        }

        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        var expiresAt = now.plus(LIFETIME);
        var invitation = records.save(GroupInvitation.claim(groupId, actor, guestId, cleanEmail, digest(token), expiresAt));
        groups.audit(groupId, actor, "GUEST_CLAIM_ISSUED", invitation.id, null, null);
        return new Issued(token, expiresAt);
    }

    @Transactional(readOnly = true)
    public Preview preview(UUID actor, String token) {
        var invite = records.findByTokenDigest(digest(token)).orElseThrow(CollaborationProblem::missing);
        checkClaim(invite, actor);
        String groupName = jdbc.sql("select name from expense_groups where id = :id")
                .param("id", invite.groupId).query(String.class).single();
        String inviter = directory.people(List.of(invite.createdBy)).get(invite.createdBy).displayName();
        return new Preview(groupName, inviter);
    }

    @Transactional
    public void respond(UUID actor, String token, GroupInvitation.Status decision) {
        byte[] tokenDigest = digest(token);
        var gate = jdbc.sql("select group_id, recipient_email from group_invitations where token_digest = :digest")
                .param("digest", tokenDigest).query(ClaimGate.class).optional().orElseThrow(CollaborationProblem::missing);
        requireEmailOwner(gate.recipientEmail(), actor);
        Groups.requireOpen(groups.lock(gate.groupId()));
        var invite = records.findByTokenDigest(tokenDigest).orElseThrow(CollaborationProblem::missing);
        checkClaim(invite, actor);
        if (decision == GroupInvitation.Status.ACCEPTED) {
            var guest = participants.findByGroupIdAndId(invite.groupId, invite.guestId).orElseThrow(CollaborationProblem::missing);
            if (guest.accountId != null || guest.departedAt != null || participants.existsByGroupIdAndAccountId(invite.groupId, actor)) {
                throw CollaborationProblem.conflict("guest-claim-conflict", "This claim conflicts with an existing group membership.");
            }
            guest.accountId = actor;
            guest.role = GroupParticipant.Role.MEMBER;
            guest.accountLinkedAt = clock.instant();
            groups.audit(invite.groupId, actor, "GUEST_CLAIMED", guest.id, null, guest.role);
        }
        invitations.resolve(invite, actor, decision);
    }

    private void checkClaim(GroupInvitation invite, UUID actor) {
        requireEmailOwner(invite.recipientEmail, actor);
        if (invite.status != GroupInvitation.Status.PENDING || !clock.instant().isBefore(invite.expiresAt)) {
            throw CollaborationProblem.missing();
        }
    }

    private void requireEmailOwner(String email, UUID actor) {
        if (directory.uniqueVerifiedEmailOwner(email).filter(actor::equals).isEmpty()) {
            throw CollaborationProblem.missing();
        }
    }

    private static byte[] digest(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }

    record Issued(String token, Instant expiresAt) {}
    record Preview(String groupName, String inviterName) {}
    private record ClaimGate(UUID groupId, String recipientEmail) {}
}
