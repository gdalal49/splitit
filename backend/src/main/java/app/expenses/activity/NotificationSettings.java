package app.expenses.activity;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class NotificationSettings {
    private final JdbcClient jdbc;
    private final VapidPush push;

    NotificationSettings(JdbcClient jdbc, VapidPush push) {
        this.jdbc = jdbc;
        this.push = push;
    }

    @Transactional(readOnly = true)
    public Settings get(UUID account, String session) {
        var prefs = jdbc.sql("select expenses, payments, membership from notification_preferences where account_id = :account")
                .param("account", account).query(Preferences.class).optional().orElse(new Preferences(true, true, true));
        boolean subscribed = jdbc.sql("""
                select exists (select 1 from push_subscriptions where account_id = :account and session_id = :session)
                """).param("account", account).param("session", session).query(Boolean.class).single();
        return new Settings(prefs, subscribed, push.publicKey());
    }

    @Transactional
    public Settings update(UUID account, String session, Preferences prefs) {
        jdbc.sql("""
                insert into notification_preferences (account_id, expenses, payments, membership)
                values (:account, :expenses, :payments, :membership)
                on conflict (account_id) do update set expenses = excluded.expenses, payments = excluded.payments,
                    membership = excluded.membership
                """).param("account", account).param("expenses", prefs.expenses()).param("payments", prefs.payments())
                .param("membership", prefs.membership()).update();
        return get(account, session);
    }

    @Transactional
    public void subscribe(UUID account, String session, String endpoint) {
        if (push.publicKey() == null) throw new ActivityProblem(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                "push-unavailable", "Web Push is unavailable.");
        try {
            VapidPush.endpoint(endpoint);
        } catch (IllegalArgumentException error) {
            throw new ActivityProblem(org.springframework.http.HttpStatus.BAD_REQUEST,
                    "invalid-push-endpoint", "Unsupported push endpoint.");
        }
        jdbc.sql("""
                select session_id from spring_session where session_id = :session and principal_name = :account for update
                """).param("session", session).param("account", account.toString()).query(String.class).optional()
                .orElseThrow(() -> new ActivityProblem(org.springframework.http.HttpStatus.UNAUTHORIZED,
                        "sign-in-required", "Sign in again to register this browser."));
        jdbc.sql("delete from push_subscriptions where session_id = :session and endpoint <> :endpoint")
                .param("session", session).param("endpoint", endpoint).update();
        jdbc.sql("""
                insert into push_subscriptions (id, account_id, session_id, endpoint) values (:id, :account, :session, :endpoint)
                on conflict (endpoint) do update set account_id = excluded.account_id,
                    session_id = excluded.session_id, subscribed_at = excluded.subscribed_at
                where push_subscriptions.session_id <> excluded.session_id
                """)
                .param("id", UUID.randomUUID()).param("account", account).param("session", session).param("endpoint", endpoint).update();
        // A browser subscription reassigned after signing in must never inherit the previous session's deliveries.
        jdbc.sql("""
                delete from push_deliveries d using push_subscriptions s
                where d.subscription_id = s.id and s.session_id = :session and exists (
                    select 1 from notification_outbox o where o.event_id = d.event_id and o.occurred_at < s.subscribed_at)
                """).param("session", session).update();
    }

    @Transactional
    public void unsubscribe(UUID account, String session) {
        jdbc.sql("delete from push_subscriptions where account_id = :account and session_id = :session")
                .param("account", account).param("session", session).update();
    }

    record Preferences(@NotNull Boolean expenses, @NotNull Boolean payments, @NotNull Boolean membership) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Settings(Preferences preferences, boolean deviceSubscribed, String vapidPublicKey) {}
}
