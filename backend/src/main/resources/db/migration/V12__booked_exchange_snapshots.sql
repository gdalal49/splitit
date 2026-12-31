create table exchange_quotes (
    id uuid primary key,
    group_id uuid not null references expense_groups (id),
    actor_id uuid not null references accounts (id),
    transaction_date date not null,
    original_currency varchar(3) not null,
    base_currency varchar(3) not null,
    original_minor bigint not null check (original_minor > 0),
    base_minor bigint not null check (base_minor > 0),
    method varchar(12) not null check (method in ('AUTOMATIC','CUSTOM','ACTUAL')),
    rate numeric not null check (rate > 0),
    rate_date date,
    provider varchar(40),
    cached boolean not null,
    expires_at timestamptz not null,
    unique (group_id, id),
    check (original_currency <> base_currency),
    check ((method = 'AUTOMATIC') = (provider is not null and rate_date is not null)),
    check (not cached or method = 'AUTOMATIC')
);

alter table expense_revisions add column exchange_quote_id uuid;
alter table expense_revisions add constraint expense_exchange_quote_context
    foreign key (context_id, exchange_quote_id) references exchange_quotes (group_id, id);
alter table expense_revisions add constraint expense_exchange_quote_required
    check ((exchange_quote_id is null) = (original_currency = base_currency));

alter table settlements add column exchange_quote_id uuid;
alter table settlements add constraint settlement_exchange_quote_context
    foreign key (context_id, exchange_quote_id) references exchange_quotes (group_id, id);
alter table settlements add constraint settlement_exchange_quote_required
    check ((exchange_quote_id is null) = (original_currency = base_currency));
