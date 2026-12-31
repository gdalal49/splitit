package app.expenses.collaboration.groups;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "group_invitations")
class GroupInvitation {
    @Id
    UUID id;
    UUID groupId;
    UUID createdBy;
    UUID recipientId;
    UUID guestId;
    String recipientEmail;
    byte[] tokenDigest;
    Instant expiresAt;
    @Enumerated(EnumType.STRING)
    Status status;
    Instant respondedAt;
    @Version
    Long version;

    protected GroupInvitation() {}

    GroupInvitation(UUID groupId, UUID actor, UUID recipientId) {
        id = UUID.randomUUID();
        this.groupId = groupId;
        this.recipientId = recipientId;
        createdBy = actor;
        status = Status.PENDING;
    }

    static GroupInvitation claim(UUID groupId, UUID actor, UUID guestId, String email, byte[] digest, Instant expiresAt) {
        var invitation = new GroupInvitation(groupId, actor, null);
        invitation.guestId = guestId;
        invitation.recipientEmail = email;
        invitation.tokenDigest = digest;
        invitation.expiresAt = expiresAt;
        return invitation;
    }

    enum Status { PENDING, ACCEPTED, DECLINED, REVOKED, EXPIRED }
}
