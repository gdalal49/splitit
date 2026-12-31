create table expense_categories (
    code varchar(32) primary key,
    label varchar(80) not null,
    sort_order integer not null unique
);

insert into expense_categories (code, label, sort_order) values
    ('GENERAL', 'General', 0),
    ('FOOD_DRINK', 'Food and drink', 1),
    ('GROCERIES', 'Groceries', 2),
    ('TRANSPORT', 'Transport', 3),
    ('LODGING', 'Lodging', 4),
    ('ENTERTAINMENT', 'Entertainment', 5),
    ('UTILITIES', 'Utilities', 6),
    ('SHOPPING', 'Shopping', 7);

create table expense_contexts (
    id uuid primary key,
    group_id uuid not null unique references expense_groups (id),
    unique (id, group_id)
);

create table expense_context_participants (
    context_id uuid not null,
    participant_id uuid not null,
    group_id uuid not null,
    primary key (context_id, participant_id),
    foreign key (context_id, group_id) references expense_contexts (id, group_id),
    foreign key (group_id, participant_id) references group_participants (group_id, id)
);

create table expenses (
    id uuid primary key,
    context_id uuid not null references expense_contexts (id),
    created_by uuid not null references accounts (id),
    current_revision_id uuid not null,
    version bigint not null default 0 check (version >= 0),
    unique (context_id, id)
);

create table expense_revisions (
    id uuid primary key,
    context_id uuid not null,
    expense_id uuid not null,
    version bigint not null check (version >= 0),
    description varchar(160) not null,
    expense_date date not null,
    category_code varchar(32) not null references expense_categories (code),
    notes varchar(2000),
    original_amount_minor bigint not null check (original_amount_minor > 0),
    original_currency varchar(3) not null check (original_currency collate "C" ~ '^[A-Z]{3}$'),
    base_amount_minor bigint not null check (base_amount_minor > 0),
    base_currency varchar(3) not null check (base_currency collate "C" ~ '^[A-Z]{3}$'),
    split_strategy varchar(10) not null check (split_strategy in ('EQUAL', 'EXACT', 'PERCENTAGE')),
    recorded_by uuid not null references accounts (id),
    recorded_at timestamptz not null default current_timestamp,
    operation varchar(6) not null check (operation in ('CREATE', 'EDIT')),
    write_key uuid not null,
    request_digest varchar(64) not null,
    check ((operation = 'CREATE') = (version = 0)),
    unique (context_id, id),
    unique (expense_id, id, version),
    unique (expense_id, version),
    unique (context_id, recorded_by, operation, write_key),
    foreign key (context_id, expense_id) references expenses (context_id, id)
);

alter table expenses add constraint expense_current_revision_fk
    foreign key (id, current_revision_id, version) references expense_revisions (expense_id, id, version)
    deferrable initially deferred;

create index expense_revisions_list on expense_revisions (context_id, expense_date desc, expense_id desc);

create table expense_payers (
    context_id uuid not null,
    revision_id uuid not null,
    participant_id uuid not null,
    original_amount_minor bigint not null check (original_amount_minor > 0),
    base_amount_minor bigint not null check (base_amount_minor >= 0),
    primary key (revision_id, participant_id),
    foreign key (context_id, revision_id) references expense_revisions (context_id, id),
    foreign key (context_id, participant_id) references expense_context_participants (context_id, participant_id)
);

create table expense_splits (
    context_id uuid not null,
    revision_id uuid not null,
    participant_id uuid not null,
    original_amount_minor bigint not null check (original_amount_minor >= 0),
    base_amount_minor bigint not null check (base_amount_minor >= 0),
    percentage numeric(9,6) check (percentage > 0 and percentage <= 100),
    primary key (revision_id, participant_id),
    foreign key (context_id, revision_id) references expense_revisions (context_id, id),
    foreign key (context_id, participant_id) references expense_context_participants (context_id, participant_id)
);
