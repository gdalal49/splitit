alter table settlement_audit add column guest_id uuid;
alter table settlement_audit add constraint settlement_audit_guest_fk
    foreign key (context_id, guest_id) references expense_context_participants (context_id, participant_id);

update settlement_audit a
set guest_id = sub.guest_id
from (
    select distinct on (a2.id) a2.id as audit_id, l.guest_id
    from settlement_audit a2
    join settlement_guest_links l on l.settlement_id = a2.settlement_id
        and l.reversal_id is not distinct from a2.reversal_id
        and l.closed_at = a2.occurred_at
    where a2.source = 'GUEST_LINK'
    order by a2.id, l.expires_at desc, l.id desc
) sub
where a.id = sub.audit_id;

create or replace view ledger_activity as
select r.id, ec.group_id, ec.direct_context_id, 'EXPENSE'::text as kind,
       case r.operation when 'CREATE' then 'EXPENSE_CREATED' else 'EXPENSE_EDITED' end as action,
       r.recorded_by as actor_id, r.recorded_at as occurred_at, r.expense_id as record_id,
       r.description::text as subject_name, null::text as source, false as self_confirmed,
       null::text as previous_role, null::text as new_role
from expense_revisions r join expense_contexts ec on ec.id = r.context_id
union all
select a.id, ec.group_id, ec.direct_context_id, 'PAYMENT', a.action,
       a.actor_id, a.occurred_at, a.settlement_id,
       case when a.source = 'GUEST_LINK' then p.guest_name end, a.source, a.self_confirmed, null, null
from settlement_audit a
join expense_contexts ec on ec.id = a.context_id
left join group_participants p on a.source = 'GUEST_LINK' and p.id = a.guest_id and p.group_id = ec.group_id
where a.action <> 'GUEST_LINK_ISSUED'
union all
select a.id, a.group_id, null, 'MEMBERSHIP', a.action,
       a.actor_id, a.occurred_at, a.group_id, coalesce(
           case when p.account_linked_at > a.occurred_at then p.guest_name end,
           subject.display_name, p.guest_name), null, false, a.previous_role, a.new_role
from group_audit a
left join group_participants p on p.group_id = a.group_id and p.id = a.subject_id
left join accounts subject on subject.id = p.account_id
where a.action in ('GROUP_CREATED', 'MEMBER_JOINED', 'MEMBER_LEFT', 'MEMBER_REMOVED', 'ROLE_CHANGED',
                   'GUEST_ADDED', 'GUEST_CLAIMED', 'GROUP_ARCHIVED', 'GROUP_RESTORED',
                   'SIMPLIFICATION_ENABLED', 'SIMPLIFICATION_DISABLED');
