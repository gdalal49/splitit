create table expense_groups (
    id uuid primary key,
    name varchar(100) not null,
    base_currency varchar(3) not null check (base_currency collate "C" ~ '^[A-Z]{3}$'),
    created_by uuid not null references accounts (id),
    version bigint not null default 0,
    created_at timestamptz not null default current_timestamp
);

create table group_participants (
    id uuid primary key,
    group_id uuid not null references expense_groups (id),
    account_id uuid not null references accounts (id),
    role varchar(6) not null check (role in ('ADMIN', 'MEMBER')),
    hidden boolean not null default false,
    version bigint not null default 0,
    joined_at timestamptz not null default current_timestamp,
    unique (group_id, account_id),
    unique (group_id, id)
);

create index group_participants_account on group_participants (account_id, group_id);

create table group_audit (
    id uuid primary key,
    group_id uuid not null references expense_groups (id),
    actor_id uuid not null references accounts (id),
    action varchar(32) not null,
    subject_id uuid not null,
    previous_role varchar(6),
    new_role varchar(6),
    occurred_at timestamptz not null default current_timestamp
);

create index group_audit_context on group_audit (group_id, occurred_at);
