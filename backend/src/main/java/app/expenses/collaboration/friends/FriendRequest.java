package app.expenses.collaboration.friends;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "friend_requests")
class FriendRequest {
    @Id
    UUID id;
    UUID senderId;
    UUID recipientId;
    @Enumerated(EnumType.STRING)
    Status status;
    Instant createdAt;
    Instant respondedAt;

    protected FriendRequest() {}

    enum Status { PENDING, ACCEPTED, DECLINED }
}
