alter table group_participants alter column account_id drop not null;
alter table group_participants alter column role drop not null;
alter table group_participants add column guest_name varchar(100);
alter table group_participants add constraint group_participant_identity check (
    (account_id is not null and role is not null)
    or (account_id is null and role is null and guest_name is not null and not hidden)
);

create table group_invitations (
    id uuid primary key,
    group_id uuid not null references expense_groups (id),
    created_by uuid not null references accounts (id),
    recipient_id uuid not null references accounts (id),
    status varchar(10) not null check (status in ('PENDING', 'ACCEPTED', 'DECLINED', 'REVOKED')),
    created_at timestamptz not null default current_timestamp,
    responded_at timestamptz,
    version bigint not null default 0,
    check ((status = 'PENDING') = (responded_at is null))
);

create unique index group_invitations_pending_account on group_invitations (group_id, recipient_id)
    where status = 'PENDING';
create index group_invitations_inbox on group_invitations (recipient_id, created_at) where status = 'PENDING';
