package app.expenses.activity;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional(propagation = Propagation.MANDATORY)
public class ActivityOutbox {
    private final JdbcClient jdbc;

    ActivityOutbox(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void expense(UUID revision, UUID actor) {
        jdbc.sql("""
                insert into notification_outbox (event_id, kind, recipients)
                select r.id, 'EXPENSE', array(
                    select distinct coalesce(g.account_id, d.account_id)
                    from expense_context_participants p
                    left join group_participants g on g.id = p.participant_id and g.departed_at is null
                    left join direct_participants d on d.id = p.participant_id
                    where p.context_id = r.context_id and coalesce(g.account_id, d.account_id) <> :actor
                      and p.participant_id in (
                        select ep.participant_id from expense_payers ep
                        where ep.revision_id in (r.id, prior.id)
                        union select es.participant_id from expense_splits es
                        where es.revision_id in (r.id, prior.id)
                      )
                )
                from expense_revisions r
                left join expense_revisions prior on prior.expense_id = r.expense_id and prior.version = r.version - 1
                where r.id = :event
                """).param("event", revision).param("actor", actor).update();
    }

    public void payment(UUID event) {
        jdbc.sql("""
                insert into notification_outbox (event_id, kind, recipients)
                select a.id, 'PAYMENT', array(
                    select distinct coalesce(g.account_id, d.account_id)
                    from expense_context_participants p
                    left join group_participants g on g.id = p.participant_id and g.departed_at is null
                    left join direct_participants d on d.id = p.participant_id
                    where p.context_id = a.context_id and coalesce(g.account_id, d.account_id) is not null
                      and coalesce(g.account_id, d.account_id) is distinct from a.actor_id
                      and p.participant_id in (s.payer_id, s.recipient_id)
                )
                from settlement_audit a join settlements s on s.id = a.settlement_id
                where a.id = :event and a.action <> 'GUEST_LINK_ISSUED'
                  and (a.action <> 'PAYMENT_RECORDED' or a.source = 'PAYER')
                """).param("event", event).update();
    }

    public void membership(UUID event) {
        jdbc.sql("""
                insert into notification_outbox (event_id, kind, recipients)
                select a.id, 'MEMBERSHIP', array(
                    select p.account_id from group_participants p
                    where p.group_id = a.group_id and p.departed_at is null and p.account_id <> a.actor_id
                      and (a.action <> 'ROLE_CHANGED' or p.id = a.subject_id)
                )
                from group_audit a
                where a.id = :event and a.action in
                    ('MEMBER_JOINED', 'MEMBER_LEFT', 'MEMBER_REMOVED', 'ROLE_CHANGED', 'GUEST_ADDED', 'GUEST_CLAIMED')
                """).param("event", event).update();
    }
}
