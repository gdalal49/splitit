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
@Table(name = "group_participants")
class GroupParticipant {
    @Id
    UUID id;
    UUID groupId;
    UUID accountId;
    String guestName;
    Instant accountLinkedAt;
    Instant departedAt;
    @Enumerated(EnumType.STRING)
    Role role;
    @Version
    Long version;

    protected GroupParticipant() {}

    GroupParticipant(UUID groupId, UUID accountId, Role role) {
        id = UUID.randomUUID();
        this.groupId = groupId;
        this.accountId = accountId;
        this.role = role;
    }

    static GroupParticipant guest(UUID groupId, String name) {
        var guest = new GroupParticipant(groupId, null, null);
        guest.guestName = name;
        return guest;
    }

    enum Role { ADMIN, MEMBER }
}
