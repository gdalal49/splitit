package app.expenses.collaboration.friends;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FriendshipLedger {
    private final JdbcClient jdbc;

    FriendshipLedger(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(Pair pair) {
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:pair, 0))")
                .param("pair", "friendship:" + pair.first() + ":" + pair.second())
                .query((row, index) -> true).single();
    }

    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public boolean active(Pair pair) {
        return jdbc.sql("""
                select exists (select from friend_requests where least(sender_id, recipient_id) = :first
                    and greatest(sender_id, recipient_id) = :second and status = 'ACCEPTED' and ended_at is null)
                """).param("first", pair.first()).param("second", pair.second()).query(Boolean.class).single();
    }

    public record Pair(UUID first, UUID second) {
        public static Pair of(UUID first, UUID second) {
            return first.toString().compareTo(second.toString()) <= 0 ? new Pair(first, second) : new Pair(second, first);
        }
    }
}
