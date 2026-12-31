package app.expenses.activity;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ActivityFeed {
    private static final int PAGE_SIZE = 25;
    private static final String CONTEXTS = """
            left join expense_groups g on g.id = a.group_id
            left join direct_contexts d on d.id = a.direct_context_id
            left join accounts peer on peer.id = case when d.first_account_id = :account
                then d.second_account_id else d.first_account_id end
            """;
    private static final String VISIBILITY = """
            (exists (select 1 from group_participants member
                      where member.group_id = a.group_id and member.account_id = :account and member.departed_at is null)
             or :account in (d.first_account_id, d.second_account_id))
            """;
    private static final String PROJECTION = """
            select a.id, a.occurred_at, a.kind, a.action, a.record_id, a.group_id, peer.id as friend_id,
                   coalesce(g.name, peer.display_name) as context_name,
                   coalesce(actor.display_name, a.subject_name, 'Guest') as actor_name,
                   case when a.actor_id is not null then a.subject_name end as subject_name,
                   a.source, a.self_confirmed, a.previous_role, a.new_role
            """;
    private static final String ORDER = """
            and (cast(:before as timestamptz) is null or (a.occurred_at, a.id) < (:before, :id))
            order by a.occurred_at desc, a.id desc limit 26
            """;
    private final JdbcClient jdbc;

    ActivityFeed(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public ActivityPage activity(UUID account, String cursor) {
        var rows = page(PROJECTION + ", false as read from ledger_activity a " + CONTEXTS
                + " left join accounts actor on actor.id = a.actor_id where " + VISIBILITY, account, cursor, "activity");
        return new ActivityPage(rows.stream().limit(PAGE_SIZE).map(NotificationEntry::activity).toList(),
                next(account, rows, "activity"));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public NotificationPage notifications(UUID account, String cursor) {
        var rows = page(PROJECTION + ", n.read_at is not null as read from in_app_notifications n join ledger_activity a on a.id = n.event_id "
                + CONTEXTS
                + " left join accounts actor on actor.id = a.actor_id where n.account_id = :account and " + VISIBILITY,
                account, cursor, "notifications");
        long unread = jdbc.sql("select count(*) from in_app_notifications n join ledger_activity a on a.id = n.event_id "
                + CONTEXTS
                + " where n.account_id = :account and n.read_at is null and " + VISIBILITY)
                .param("account", account).query(Long.class).single();
        return new NotificationPage(rows.stream().limit(PAGE_SIZE).toList(), unread, next(account, rows, "notifications"));
    }

    @Transactional
    public void read(UUID account, UUID id) {
        int changed = jdbc.sql("""
                update in_app_notifications set read_at = coalesce(read_at, current_timestamp)
                where account_id = :account and event_id = :id
                and exists (select 1 from ledger_activity a
                """ + CONTEXTS + " where a.id = :id and " + VISIBILITY + ")")
                .param("account", account).param("id", id).update();
        if (changed == 0) throw new ActivityProblem(org.springframework.http.HttpStatus.NOT_FOUND, "not-found", "Notification is unavailable.");
    }

    private List<NotificationEntry> page(String sql, UUID account, String cursor, String stream) {
        var key = Cursor.parse(account, cursor, stream);
        return jdbc.sql(sql + ORDER).param("account", account).param("before", key.time()).param("id", key.id())
                .query((row, i) -> {
                    UUID group = row.getObject("group_id", UUID.class);
                    String kind = row.getString("kind");
                    String root = group == null ? "/friends/" + row.getObject("friend_id") : "/groups/" + group;
                    String path = switch (kind) {
                        case "EXPENSE" -> root + "/expenses/" + row.getObject("record_id");
                        case "PAYMENT" -> root + "/balances?payment=" + row.getObject("record_id");
                        default -> root;
                    };
                    var entry = new ActivityEntry(row.getObject("id", UUID.class), row.getObject("occurred_at", OffsetDateTime.class),
                            row.getString("action"), kind, row.getString("context_name"), row.getString("actor_name"),
                            row.getString("subject_name"), row.getString("source"), row.getString("previous_role"),
                            row.getString("new_role"), row.getBoolean("self_confirmed"), path);
                    return new NotificationEntry(entry, row.getBoolean("read"));
                }).list();
    }

    private static String next(UUID account, List<NotificationEntry> rows, String stream) {
        if (rows.size() <= PAGE_SIZE) return null;
        var last = rows.get(PAGE_SIZE - 1).activity();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                (stream + "/" + account + "/" + last.occurredAt() + "/" + last.id()).getBytes(StandardCharsets.US_ASCII));
    }

    private record Cursor(OffsetDateTime time, UUID id) {
        static Cursor parse(UUID account, String cursor, String stream) {
            if (cursor == null) return new Cursor(null, null);
            try {
                if (cursor.length() > 256) throw new IllegalArgumentException();
                String[] fields = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.US_ASCII).split("/");
                if (fields.length != 4 || !stream.equals(fields[0]) || !account.toString().equals(fields[1])) {
                    throw new IllegalArgumentException();
                }
                return new Cursor(OffsetDateTime.parse(fields[2]), UUID.fromString(fields[3]));
            } catch (IllegalArgumentException | java.time.DateTimeException error) {
                throw new ActivityProblem(org.springframework.http.HttpStatus.BAD_REQUEST, "invalid-cursor", "Invalid page cursor.");
            }
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ActivityEntry(UUID id, OffsetDateTime occurredAt, String action, String kind, String contextName,
                         String actorName, String subjectName, String source, String previousRole, String newRole,
                         boolean selfConfirmed, String path) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ActivityPage(List<ActivityEntry> items, String nextCursor) {}

    record NotificationEntry(ActivityEntry activity, boolean read) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record NotificationPage(List<NotificationEntry> items, long unreadCount, String nextCursor) {}
}
