create table exchange_rate_cache (
    provider varchar(40) not null,
    original_currency varchar(3) not null,
    base_currency varchar(3) not null,
    effective_date date not null,
    rate numeric not null check (rate > 0),
    fetched_at timestamptz not null,
    primary key (provider, original_currency, base_currency, effective_date),
    check (original_currency <> base_currency)
);
