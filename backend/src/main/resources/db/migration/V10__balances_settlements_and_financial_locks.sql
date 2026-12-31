alter table expense_groups add column simplified boolean not null default true;
alter table expense_groups add column mode_version bigint not null default 0;
alter table expense_groups add column archived_at timestamptz;
alter table group_participants add column departed_at timestamptz;
alter table expenses add column financially_locked boolean not null default false;

create table settlements (
    id uuid primary key,
    context_id uuid not null references expense_contexts (id),
    payer_id uuid not null,
    recipient_id uuid not null,
    original_minor bigint not null check (original_minor > 0),
    base_minor bigint not null check (base_minor > 0),
    original_currency varchar(3) not null,
    base_currency varchar(3) not null,
    paid_on date not null,
    method varchar(60) not null,
    suggested boolean not null,
    state varchar(12) not null check (state in ('PENDING','CONFIRMED','REJECTED','WITHDRAWN')),
    ledger_digest char(64) not null,
    created_by uuid not null references accounts (id),
    created_at timestamptz not null default current_timestamp,
    write_key uuid not null,
    request_digest char(64) not null,
    resolved_by uuid references accounts (id),
    resolution_source varchar(30),
    resolved_at timestamptz,
    self_confirmed boolean not null default false,
    check (payer_id <> recipient_id),
    check ((state = 'PENDING') = (resolved_at is null)),
    check ((state = 'PENDING') = (resolution_source is null)),
    check (not self_confirmed or (state = 'CONFIRMED' and resolution_source = 'ADMIN')),
    unique (context_id, id),
    unique (context_id, created_by, write_key),
    foreign key (context_id, payer_id) references expense_context_participants (context_id, participant_id),
    foreign key (context_id, recipient_id) references expense_context_participants (context_id, participant_id)
);

create index settlements_context_created on settlements (context_id, created_at desc, id desc);

create table settlement_allocations (
    context_id uuid not null,
    settlement_id uuid not null,
    debtor_id uuid not null,
    creditor_id uuid not null,
    base_minor bigint not null check (base_minor > 0),
    primary key (settlement_id, debtor_id, creditor_id),
    check (debtor_id <> creditor_id),
    foreign key (context_id, settlement_id) references settlements (context_id, id),
    foreign key (context_id, debtor_id) references expense_context_participants (context_id, participant_id),
    foreign key (context_id, creditor_id) references expense_context_participants (context_id, participant_id)
);

create table settlement_reversals (
    id uuid primary key,
    settlement_id uuid not null references settlements (id),
    requested_by uuid not null references accounts (id),
    requested_at timestamptz not null default current_timestamp,
    write_key uuid not null,
    state varchar(10) not null check (state in ('PENDING','APPROVED','REJECTED')),
    resolved_by uuid references accounts (id),
    resolution_source varchar(30),
    resolved_at timestamptz,
    check ((state = 'PENDING') = (resolved_at is null)),
    check ((state = 'PENDING') = (resolution_source is null)),
    unique (settlement_id, id),
    unique (settlement_id, requested_by, write_key)
);

create unique index settlement_one_pending_or_approved_reversal on settlement_reversals (settlement_id)
    where state in ('PENDING','APPROVED');

create table settlement_guest_links (
    id uuid primary key,
    settlement_id uuid not null references settlements (id),
    reversal_id uuid,
    guest_id uuid not null,
    token_digest char(64) not null unique,
    created_by uuid not null references accounts (id),
    expires_at timestamptz not null,
    closed_at timestamptz,
    foreign key (settlement_id, reversal_id) references settlement_reversals (settlement_id, id)
);

create index settlement_guest_links_scope on settlement_guest_links (settlement_id, reversal_id);

create table settlement_audit (
    id uuid primary key,
    context_id uuid not null,
    settlement_id uuid not null,
    reversal_id uuid references settlement_reversals (id),
    actor_id uuid references accounts (id),
    action varchar(32) not null,
    source varchar(30) not null,
    self_confirmed boolean not null default false,
    occurred_at timestamptz not null default current_timestamp,
    foreign key (context_id, settlement_id) references settlements (context_id, id)
);
