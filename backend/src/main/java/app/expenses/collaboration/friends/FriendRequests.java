package app.expenses.collaboration.friends;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import app.expenses.collaboration.CollaborationProblem;
import app.expenses.identity.AccountDirectory;
import app.expenses.identity.AccountDirectory.Person;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class FriendRequests {
    private final FriendRequestRepository requests;
    private final AccountDirectory directory;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final FriendshipLedger friendship;

    FriendRequests(FriendRequestRepository requests, AccountDirectory directory, JdbcClient jdbc, Clock clock,
            FriendshipLedger friendship) {
        this.requests = requests;
        this.directory = directory;
        this.jdbc = jdbc;
        this.clock = clock;
        this.friendship = friendship;
    }

    @Transactional(readOnly = true)
    public Relationships list(UUID actor) {
        List<RelationshipRow> rows = jdbc.sql("""
                select id, case when sender_id = :actor then recipient_id else sender_id end as other_id,
                       sender_id <> :actor as incoming, status
                from friend_requests
                where (sender_id = :actor or recipient_id = :actor) and status in ('PENDING', 'ACCEPTED') and ended_at is null
                order by created_at desc, id
                """).param("actor", actor).query(RelationshipRow.class).list();
        var people = directory.people(rows.stream().map(RelationshipRow::otherId).distinct().toList());
        return new Relationships(
                rows.stream().filter(row -> row.status().equals("ACCEPTED")).map(row -> people.get(row.otherId())).toList(),
                rows.stream().filter(row -> row.status().equals("PENDING"))
                        .map(row -> new PendingRequest(row.id(), people.get(row.otherId()), row.incoming())).toList());
    }

    @Transactional
    public void send(UUID actor, UUID recipient) {
        if (actor.equals(recipient)) {
            throw CollaborationProblem.invalid("Choose someone other than yourself.");
        }
        if (!directory.exists(recipient)) {
            throw CollaborationProblem.missing();
        }
        friendship.lock(FriendshipLedger.Pair.of(actor, recipient));
        int created = jdbc.sql("""
                insert into friend_requests (id, sender_id, recipient_id, status)
                values (:id, :actor, :recipient, 'PENDING') on conflict do nothing
                """).param("id", UUID.randomUUID()).param("actor", actor).param("recipient", recipient).update();
        if (created == 0) {
            var existing = jdbc.sql("""
                    select exists (select from friend_requests where sender_id = :actor and recipient_id = :recipient
                        and status = 'PENDING')
                    """).param("actor", actor).param("recipient", recipient).query(Boolean.class).single();
            if (!existing) {
                throw CollaborationProblem.conflict("friend-request-exists", "A friendship or incoming request already exists.");
            }
        }
    }

    @Transactional
    public void respond(UUID actor, UUID requestId, FriendRequest.Status decision) {
        UUID sender = requests.senderForRecipient(requestId, actor).orElseThrow(CollaborationProblem::missing);
        friendship.lock(FriendshipLedger.Pair.of(sender, actor));
        FriendRequest request = requests.findForRecipient(requestId, actor).orElseThrow(CollaborationProblem::missing);
        if (request.status == decision) {
            return;
        }
        if (request.status != FriendRequest.Status.PENDING) {
            throw CollaborationProblem.conflict("friend-request-closed", "This friend request has already been answered.");
        }
        request.status = decision;
        request.respondedAt = clock.instant();
    }

    @Transactional
    public void unfriend(UUID actor, UUID friendId) {
        if (actor.equals(friendId)) {
            throw CollaborationProblem.missing();
        }
        friendship.lock(FriendshipLedger.Pair.of(actor, friendId));
        int updated = jdbc.sql("""
                update friend_requests
                set ended_at = :now
                where least(sender_id, recipient_id) = least(cast(:actor as uuid), cast(:friend as uuid))
                  and greatest(sender_id, recipient_id) = greatest(cast(:actor as uuid), cast(:friend as uuid))
                  and status = 'ACCEPTED'
                  and ended_at is null
                """).param("now", clock.instant().atOffset(java.time.ZoneOffset.UTC))
                .param("actor", actor).param("friend", friendId).update();
        if (updated == 0) {
            throw CollaborationProblem.missing();
        }
    }

    record Relationships(List<Person> friends, List<PendingRequest> requests) {}
    record PendingRequest(UUID id, Person person, boolean incoming) {}
    private record RelationshipRow(UUID id, UUID otherId, boolean incoming, String status) {}
}

interface FriendRequestRepository extends JpaRepository<FriendRequest, UUID> {
    @Query("select request.senderId from FriendRequest request where request.id = :id and request.recipientId = :recipient")
    Optional<UUID> senderForRecipient(UUID id, UUID recipient);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select request from FriendRequest request where request.id = :id and request.recipientId = :recipient")
    Optional<FriendRequest> findForRecipient(UUID id, UUID recipient);
}
