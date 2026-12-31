package app.expenses.fx;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class ExchangeRateCache {
    private final JdbcClient jdbc;

    ExchangeRateCache(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<ExchangeRateProvider.Rate> latest(String provider, String from, String to, LocalDate earliest, LocalDate through) {
        return jdbc.sql("""
                select effective_date as date, rate from exchange_rate_cache
                where provider = :provider and original_currency = :from and base_currency = :to
                    and effective_date between :earliest and :through
                order by effective_date desc limit 1
                """).param("provider", provider).param("from", from).param("to", to)
                .param("earliest", earliest).param("through", through)
                .query(ExchangeRateProvider.Rate.class).optional();
    }

    @Transactional
    public void refresh(String provider, String from, String to, List<ExchangeRateProvider.Rate> rates, Instant fetchedAt) {
        for (var rate : rates.stream().sorted(java.util.Comparator.comparing(ExchangeRateProvider.Rate::date)).toList()) {
            jdbc.sql("""
                    insert into exchange_rate_cache (provider, original_currency, base_currency, effective_date, rate, fetched_at)
                    values (:provider, :from, :to, :date, :rate, :time)
                    on conflict (provider, original_currency, base_currency, effective_date) do update
                    set rate = excluded.rate, fetched_at = excluded.fetched_at
                    where exchange_rate_cache.fetched_at <= excluded.fetched_at
                    """).param("provider", provider).param("from", from).param("to", to)
                    .param("date", rate.date()).param("rate", rate.rate()).param("time", fetchedAt.atOffset(ZoneOffset.UTC)).update();
        }
    }
}
