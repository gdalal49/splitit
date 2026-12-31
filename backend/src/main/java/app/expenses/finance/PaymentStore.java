package app.expenses.finance;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import app.expenses.activity.ActivityOutbox;
import app.expenses.fx.ExchangeQuote;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class PaymentStore {
    private static final String PAYMENT = """
            select id, context_id, payer_id, recipient_id, original_minor, original_currency, base_minor, base_currency,
                   paid_on, method, suggested, state, ledger_digest, created_by, request_digest, resolved_by,
                   resolution_source, self_confirmed, exchange_quote_id from settlements
            """;
    private static final String REVERSAL = """
            select id, settlement_id, requested_by, state, resolved_by, resolution_source from settlement_reversals
            """;
    private final JdbcClient jdbc;

    private final ActivityOutbox outbox;

    PaymentStore(JdbcClient jdbc, ActivityOutbox outbox) {
        this.jdbc = jdbc;
        this.outbox = outbox;
    }

    List<Payment> list(UUID context) {
        return jdbc.sql(PAYMENT + " where context_id = :context order by created_at desc, id desc")
                .param("context", context).query(Payment.class).list();
    }

    Payment get(UUID context, UUID id) {
        return jdbc.sql(PAYMENT + " where context_id = :context and id = :id")
                .param("context", context).param("id", id).query(Payment.class).optional().orElseThrow(FinanceProblem::missing);
    }

    Optional<Payment> replay(UUID context, UUID actor, UUID key) {
        return jdbc.sql(PAYMENT + " where context_id = :context and created_by = :actor and write_key = :key")
                .param("context", context).param("actor", actor).param("key", key).query(Payment.class).optional();
    }

    void insert(UUID id, UUID context, UUID actor, UUID key, Settlements.Entry entry, String currency,
            String ledgerDigest, String requestDigest, List<BalanceMath.Transfer> allocations, ExchangeQuote conversion) {
        jdbc.sql("""
                insert into settlements (id, context_id, created_by, write_key, payer_id, recipient_id, original_minor,
                    base_minor, original_currency, base_currency, paid_on, method, suggested, state, ledger_digest, request_digest, exchange_quote_id)
                values (:id,:context,:actor,:key,:payer,:recipient,:amount,:baseAmount,:originalCurrency,:currency,:paidOn,:method,
                    :suggested,'PENDING',:ledger,:request,:quote)
                """).param("id", id).param("context", context).param("actor", actor).param("key", key)
                .param("payer", entry.payerId()).param("recipient", entry.recipientId()).param("amount", entry.amount())
                .param("currency", currency).param("originalCurrency", conversion == null ? currency : conversion.originalCurrency())
                .param("baseAmount", conversion == null ? entry.amount() : conversion.baseMinor())
                .param("quote", conversion == null ? null : conversion.id()).param("paidOn", entry.paidOn()).param("method", entry.method())
                .param("suggested", entry.suggested()).param("ledger", ledgerDigest).param("request", requestDigest).update();
        for (var leg : allocations) {
            jdbc.sql("""
                    insert into settlement_allocations (context_id,settlement_id,debtor_id,creditor_id,base_minor)
                    values (:context,:id,:debtor,:creditor,:amount)
                    """).param("context", context).param("id", id).param("debtor", leg.payer())
                    .param("creditor", leg.recipient()).param("amount", leg.amount().longValueExact()).update();
        }
    }

    void resolve(Payment payment, String state, UUID actor, String source, boolean selfConfirmed) {
        resolve(payment, state, actor, source, selfConfirmed, null);
    }

    void resolve(Payment payment, String state, UUID actor, String source, boolean selfConfirmed, UUID guestId) {
        jdbc.sql("""
                update settlements set state = :state,resolved_by = :actor,resolution_source = :source,
                    resolved_at = current_timestamp,self_confirmed = :self where id = :id and state = 'PENDING'
                """).param("state", state).param("actor", actor).param("source", source).param("self", selfConfirmed)
                .param("id", payment.id()).update();
        audit(payment.contextId(), payment.id(), null, actor, state, source, selfConfirmed, guestId);
        closeLinks(payment.id(), null);
    }

    List<UUID> affected(Payment payment) {
        return jdbc.sql("""
                select debtor_id from settlement_allocations where settlement_id = :id
                union select creditor_id from settlement_allocations where settlement_id = :id
                union select cast(:payer as uuid) union select cast(:recipient as uuid)
                """).param("id", payment.id()).param("payer", payment.payerId()).param("recipient", payment.recipientId())
                .query(UUID.class).list();
    }

    List<Reversal> reversals(UUID payment) {
        return jdbc.sql(REVERSAL + " where settlement_id = :id order by requested_at desc, id desc")
                .param("id", payment).query(Reversal.class).list();
    }

    Reversal reversal(UUID payment, UUID id) {
        return jdbc.sql(REVERSAL + " where settlement_id = :payment and id = :id")
                .param("payment", payment).param("id", id).query(Reversal.class).optional().orElseThrow(FinanceProblem::missing);
    }

    Optional<Reversal> reversalReplay(UUID payment, UUID actor, UUID key) {
        return jdbc.sql(REVERSAL + " where settlement_id = :payment and requested_by = :actor and write_key = :key")
                .param("payment", payment).param("actor", actor).param("key", key).query(Reversal.class).optional();
    }

    Reversal request(Payment payment, UUID actor, UUID key) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                insert into settlement_reversals (id, settlement_id, requested_by, write_key, state)
                values (:id,:payment,:actor,:key,'PENDING')
                """).param("id", id).param("payment", payment.id()).param("actor", actor).param("key", key).update();
        audit(payment.contextId(), payment.id(), id, actor, "REVERSAL_REQUESTED", "PARTY", false);
        return reversal(payment.id(), id);
    }

    void resolveReversal(Payment payment, Reversal reversal, String state, UUID actor, String source) {
        resolveReversal(payment, reversal, state, actor, source, null);
    }

    void resolveReversal(Payment payment, Reversal reversal, String state, UUID actor, String source, UUID guestId) {
        jdbc.sql("""
                update settlement_reversals set state = :state,resolved_by = :actor,resolution_source = :source,
                    resolved_at = current_timestamp where id = :id and state = 'PENDING'
                """).param("state", state).param("actor", actor).param("source", source).param("id", reversal.id()).update();
        audit(payment.contextId(), payment.id(), reversal.id(), actor, "REVERSAL_" + state, source, false, guestId);
        closeLinks(payment.id(), reversal.id());
    }

    void audit(UUID context, UUID id, UUID reversal, UUID actor, String action, String source, boolean self) {
        audit(context, id, reversal, actor, action, source, self, null);
    }

    void audit(UUID context, UUID id, UUID reversal, UUID actor, String action, String source, boolean self, UUID guestId) {
        UUID event = UUID.randomUUID();
        jdbc.sql("""
                insert into settlement_audit (id,context_id,settlement_id,reversal_id,actor_id,action,source,self_confirmed,guest_id)
                values (:id,:context,:payment,:reversal,:actor,:action,:source,:self,:guestId)
                """).param("id", event).param("context", context).param("payment", id).param("reversal", reversal)
                .param("actor", actor).param("action", action).param("source", source).param("self", self)
                .param("guestId", guestId).update();
        outbox.payment(event);
    }

    void link(Payment payment, UUID reversal, UUID guest, UUID actor, String digest, Instant expires) {
        closeLinks(payment.id(), reversal);
        jdbc.sql("""
                insert into settlement_guest_links (id,settlement_id,reversal_id,guest_id,token_digest,created_by,expires_at)
                values (:id,:payment,:reversal,:guest,:digest,:actor,:expires)
                """).param("id", UUID.randomUUID()).param("payment", payment.id()).param("reversal", reversal)
                .param("guest", guest).param("digest", digest).param("actor", actor).param("expires", expires.atOffset(ZoneOffset.UTC)).update();
        audit(payment.contextId(), payment.id(), reversal, actor, "GUEST_LINK_ISSUED", "PARTY_OR_ADMIN", false);
    }

    Link link(String digest, Instant now) {
        return jdbc.sql("""
                select s.context_id, l.settlement_id, l.reversal_id, l.guest_id from settlement_guest_links l
                join settlements s on s.id = l.settlement_id
                where l.token_digest = :digest and l.closed_at is null and l.expires_at > :now
                """).param("digest", digest).param("now", now.atOffset(ZoneOffset.UTC)).query(Link.class).optional()
                .orElseThrow(FinanceProblem::missing);
    }

    private void closeLinks(UUID payment, UUID reversal) {
        jdbc.sql("""
                update settlement_guest_links set closed_at = current_timestamp where settlement_id = :payment
                    and reversal_id is not distinct from cast(:reversal as uuid) and closed_at is null
                """).param("payment", payment).param("reversal", reversal).update();
    }

    record Payment(UUID id, UUID contextId, UUID payerId, UUID recipientId, long originalMinor,
            String originalCurrency, long baseMinor, String baseCurrency, LocalDate paidOn, String method, boolean suggested,
            String state, String ledgerDigest, UUID createdBy, String requestDigest, UUID resolvedBy,
            String resolutionSource, boolean selfConfirmed, UUID exchangeQuoteId) {}
    record Reversal(UUID id, UUID settlementId, UUID requestedBy, String state, UUID resolvedBy, String resolutionSource) {}
    record Link(UUID contextId, UUID settlementId, UUID reversalId, UUID guestId) {}
}
