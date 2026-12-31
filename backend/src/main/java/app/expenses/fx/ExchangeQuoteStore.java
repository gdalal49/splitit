package app.expenses.fx;

import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class ExchangeQuoteStore {
    private final JdbcClient jdbc;

    ExchangeQuoteStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void registerGroupContext(UUID group) {
        jdbc.sql("insert into expense_contexts (id, group_id) values (:group, :group) on conflict (id) do nothing")
                .param("group", group).update();
    }

    void add(ExchangeQuote quote) {
        jdbc.sql("""
                insert into exchange_quotes (id,context_id,actor_id,transaction_date,original_currency,base_currency,
                    original_minor,base_minor,method,rate,rate_date,provider,cached,expires_at)
                values (:id,:context,:actor,:date,:originalCurrency,:baseCurrency,
                    :originalMinor,:baseMinor,:method,:rate,:rateDate,:provider,:cached,:expires)
                """).param("id", quote.id()).param("context", quote.contextId()).param("actor", quote.actorId())
                .param("date", quote.transactionDate()).param("originalCurrency", quote.originalCurrency())
                .param("baseCurrency", quote.baseCurrency()).param("originalMinor", quote.originalMinor())
                .param("baseMinor", quote.baseMinor()).param("method", quote.method().name()).param("rate", quote.rate())
                .param("rateDate", quote.rateDate()).param("provider", quote.provider()).param("cached", quote.cached())
                .param("expires", quote.expiresAt()).update();
    }

    Optional<ExchangeQuote> find(UUID context, UUID id) {
        return jdbc.sql("""
                select id,context_id,actor_id,transaction_date,original_currency,base_currency,original_minor,base_minor,
                    method,rate,rate_date,provider,cached,expires_at
                from exchange_quotes where context_id = :context and id = :id
                """).param("context", context).param("id", id).query(ExchangeQuote.class).optional();
    }
}
