package app.expenses.activity;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class RetentionCleanup {
    private final JdbcClient jdbc;

    RetentionCleanup(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(cron = "${app.retention.cron:0 17 3 * * *}")
    @Transactional
    public void cleanup() {
        jdbc.sql("""
                delete from push_deliveries
                where finished_at is not null
                  and finished_at < current_timestamp - interval '30 days'
                """).update();
        jdbc.sql("""
                delete from exchange_quotes q
                where q.expires_at < current_timestamp - interval '7 days'
                  and not exists (select 1 from expense_revisions r where r.exchange_quote_id = q.id)
                  and not exists (select 1 from settlements s where s.exchange_quote_id = q.id)
                """).update();
    }
}
