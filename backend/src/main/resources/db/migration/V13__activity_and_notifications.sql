create index settlement_audit_context on settlement_audit (context_id, occurred_at desc, id desc);

create view ledger_activity as
select r.id, ec.group_id, ec.direct_context_id, 'EXPENSE'::text as kind,
       case r.operation when 'CREATE' then 'EXPENSE_CREATED' else 'EXPENSE_EDITED' end as action,
       r.recorded_by as actor_id, r.recorded_at as occurred_at, r.expense_id as record_id,
       r.description::text as subject_name, null::text as source, false as self_confirmed,
       null::text as previous_role, null::text as new_role
from expense_revisions r join expense_contexts ec on ec.id = r.context_id
union all
select a.id, ec.group_id, ec.direct_context_id, 'PAYMENT', a.action,
       a.actor_id, a.occurred_at, a.settlement_id,
       case when a.source = 'GUEST_LINK' then guest.guest_name end, a.source, a.self_confirmed, null, null
from settlement_audit a
join expense_contexts ec on ec.id = a.context_id
left join lateral (
    select p.guest_name
    from settlement_guest_links l join group_participants p on p.id = l.guest_id and p.group_id = ec.group_id
    where a.source = 'GUEST_LINK' and l.settlement_id = a.settlement_id
      and l.reversal_id is not distinct from a.reversal_id and l.closed_at = a.occurred_at
    limit 1
) guest on true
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

create table notification_outbox (
    event_id uuid primary key,
    kind text not null check (kind in ('EXPENSE', 'PAYMENT', 'MEMBERSHIP')),
    recipients uuid[] not null,
    occurred_at timestamptz not null default current_timestamp,
    processed_at timestamptz
);

create index notification_outbox_ready on notification_outbox (occurred_at, event_id) where processed_at is null;

create table notification_preferences (
    account_id uuid primary key references accounts (id),
    expenses boolean not null,
    payments boolean not null,
    membership boolean not null
);

create table in_app_notifications (
    event_id uuid not null references notification_outbox (event_id),
    account_id uuid not null references accounts (id),
    read_at timestamptz,
    primary key (account_id, event_id)
);

create table push_subscriptions (
    id uuid primary key,
    account_id uuid not null references accounts (id),
    session_id char(36) not null unique references spring_session (session_id) on delete cascade on update cascade,
    endpoint varchar(2048) not null unique,
    subscribed_at timestamptz not null default current_timestamp
);

create index push_subscriptions_account on push_subscriptions (account_id);

create table push_deliveries (
    event_id uuid not null references notification_outbox (event_id),
    subscription_id uuid not null references push_subscriptions (id) on delete cascade,
    attempt integer not null default 0,
    next_attempt timestamptz not null default current_timestamp,
    finished_at timestamptz,
    primary key (event_id, subscription_id)
);

create index push_deliveries_ready on push_deliveries (next_attempt, event_id) where finished_at is null;
