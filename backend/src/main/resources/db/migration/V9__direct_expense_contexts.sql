alter table friend_requests add column ended_at timestamptz;
alter table friend_requests add constraint friend_request_ended_state check (ended_at is null or status = 'ACCEPTED');
drop index friend_requests_live_pair;
create unique index friend_requests_live_pair on friend_requests (least(sender_id, recipient_id), greatest(sender_id, recipient_id))
    where status = 'PENDING' or (status = 'ACCEPTED' and ended_at is null);

create table direct_contexts (
    id uuid primary key,
    first_account_id uuid not null references accounts (id),
    second_account_id uuid not null references accounts (id),
    base_currency varchar(3) not null check (base_currency collate "C" ~ '^[A-Z]{3}$'),
    check (first_account_id < second_account_id),
    unique (first_account_id, second_account_id)
);

create index direct_contexts_second_account on direct_contexts (second_account_id);

create table direct_participants (
    id uuid primary key,
    direct_context_id uuid not null references direct_contexts (id),
    account_id uuid not null references accounts (id),
    unique (direct_context_id, id),
    unique (direct_context_id, account_id)
);

alter table expense_contexts alter column group_id drop not null;
alter table expense_contexts add column direct_context_id uuid unique references direct_contexts (id);
alter table expense_contexts add constraint expense_context_direct_key unique (id, direct_context_id);
alter table expense_contexts add constraint expense_context_owner_check check (num_nonnulls(group_id, direct_context_id) = 1);

alter table expense_context_participants alter column group_id drop not null;
alter table expense_context_participants add column direct_context_id uuid;
alter table expense_context_participants add constraint expense_participant_owner_check check (num_nonnulls(group_id, direct_context_id) = 1);
alter table expense_context_participants add foreign key (context_id, direct_context_id) references expense_contexts (id, direct_context_id);
alter table expense_context_participants add foreign key (direct_context_id, participant_id) references direct_participants (direct_context_id, id);
