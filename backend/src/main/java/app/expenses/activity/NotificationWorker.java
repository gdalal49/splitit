package app.expenses.activity;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class NotificationWorker {
    private static final int MAX_BATCHES_PER_RUN = 10;
    private static final long PUSH_TICK_BUDGET_NANOS = java.util.concurrent.TimeUnit.SECONDS.toNanos(15);
    private final NotificationJobs jobs;
    private final VapidPush push;

    NotificationWorker(NotificationJobs jobs, VapidPush push) {
        this.jobs = jobs;
        this.push = push;
    }

    @Scheduled(fixedDelayString = "${app.notifications.poll-ms:2000}",
            initialDelayString = "${app.notifications.poll-ms:2000}")
    public void run() {
        jobs.materialize();
    }

    @Scheduled(fixedDelayString = "${app.notifications.push-poll-ms:5000}",
            initialDelayString = "${app.notifications.push-poll-ms:5000}")
    public void deliverPendingPush() {
        if (push.publicKey() == null) return;
        long deadline = System.nanoTime() + PUSH_TICK_BUDGET_NANOS;
        for (int batch = 0; batch < MAX_BATCHES_PER_RUN && System.nanoTime() < deadline; batch++) {
            var claimed = jobs.claimBatch();
            if (claimed.isEmpty()) break;
            for (var delivery : claimed) {
                int status = jobs.address(delivery).map(push::send).orElse(204);
                jobs.finish(delivery, status);
            }
            if (claimed.size() < NotificationJobs.BATCH_SIZE) break;
        }
    }
}

@Component
class NotificationJobs {
    static final int BATCH_SIZE = 50;
    private static final String ALLOWED = """
            coalesce(case e.kind when 'PAYMENT' then prefs.payments when 'EXPENSE' then prefs.expenses
                else prefs.membership end, true)
            and (exists (select 1 from group_participants p
                          where p.group_id = a.group_id and p.account_id = recipient.account_id and p.departed_at is null)
             or exists (select 1 from direct_contexts d where d.id = a.direct_context_id
                        and recipient.account_id in (d.first_account_id,d.second_account_id)))
            """;

    private final JdbcClient jdbc;

    NotificationJobs(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void materialize() {
        var events = jdbc.sql("""
                select event_id from notification_outbox where processed_at is null
                order by occurred_at, event_id limit 100 for update skip locked
                """).query(UUID.class).list();
        if (events.isEmpty()) return;

        jdbc.sql("""
                insert into in_app_notifications (event_id, account_id)
                select e.event_id, recipient.account_id from notification_outbox e
                cross join lateral unnest(e.recipients) as recipient(account_id)
                join ledger_activity a on a.id = e.event_id
                left join notification_preferences prefs on prefs.account_id = recipient.account_id
                where e.event_id in (:events) and
                """ + ALLOWED + " on conflict do nothing").param("events", events).update();
        jdbc.sql("""
                insert into push_deliveries (event_id, subscription_id)
                select n.event_id, s.id from in_app_notifications n
                join notification_outbox e on e.event_id = n.event_id
                join push_subscriptions s on s.account_id = n.account_id and s.subscribed_at <= e.occurred_at
                where n.event_id in (:events)
                  and e.occurred_at > current_timestamp - interval '1 hour'
                on conflict do nothing
                """).param("events", events).update();
        jdbc.sql("update notification_outbox set processed_at = current_timestamp where event_id in (:events)")
                .param("events", events).update();
    }

    @Transactional
    public List<Delivery> claimBatch() {
        return jdbc.sql("""
                with ready as (
                    select event_id, subscription_id from push_deliveries where finished_at is null
                      and next_attempt <= current_timestamp order by next_attempt, event_id, subscription_id
                    limit :limit for update skip locked
                )
                update push_deliveries d set attempt = d.attempt + 1, next_attempt = current_timestamp + interval '1 minute'
                from ready r where d.event_id = r.event_id and d.subscription_id = r.subscription_id
                returning d.event_id, d.subscription_id, d.attempt
                """).param("limit", BATCH_SIZE).query(Delivery.class).list();
    }

    Optional<String> address(Delivery delivery) {
        return jdbc.sql("""
                select recipient.endpoint from push_subscriptions recipient
                join spring_session s on s.session_id = recipient.session_id
                join notification_outbox e on e.event_id = :event and recipient.account_id = any(e.recipients)
                join ledger_activity a on a.id = e.event_id
                left join notification_preferences prefs on prefs.account_id = recipient.account_id
                where recipient.id = :subscription and recipient.subscribed_at <= e.occurred_at
                  and s.expiry_time > extract(epoch from current_timestamp) * 1000
                  and s.creation_time > extract(epoch from current_timestamp - interval '30 days') * 1000
                  and e.occurred_at > current_timestamp - interval '1 hour' and
                """ + ALLOWED)
                .param("event", delivery.eventId()).param("subscription", delivery.subscriptionId())
                .query(String.class).optional();
    }

    @Transactional
    public void finish(Delivery delivery, int status) {
        if (status == 404 || status == 410) {
            jdbc.sql("""
                    delete from push_subscriptions s where s.id = :subscription and exists (
                        select 1 from push_deliveries d where d.event_id = :event and d.subscription_id = s.id
                        and d.attempt = :attempt)
                    """).param("subscription", delivery.subscriptionId()).param("event", delivery.eventId())
                    .param("attempt", delivery.attempt()).update();
            return;
        }
        boolean retry = (status == 429 || status >= 500) && delivery.attempt() < 5;
        jdbc.sql("""
                update push_deliveries set
                    finished_at = case when :retry then null else current_timestamp end,
                    next_attempt = current_timestamp + (:delay * interval '1 second')
                where event_id = :event and subscription_id = :subscription and attempt = :attempt
                """).param("retry", retry).param("delay", 30 * delivery.attempt()).param("event", delivery.eventId())
                .param("subscription", delivery.subscriptionId()).param("attempt", delivery.attempt()).update();
    }

    record Delivery(UUID eventId, UUID subscriptionId, int attempt) {}
}
