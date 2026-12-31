create table accounts (
    id uuid primary key,
    display_name varchar(100) not null,
    username varchar(32),
    default_currency varchar(3),
    time_zone varchar(80),
    session_revision bigint not null default 0,
    version bigint not null default 0,
    constraint accounts_username_format check (username is null or username collate "C" ~ '^[A-Za-z0-9_]{1,32}$')
);

create unique index accounts_username_lower_key on accounts (lower(username collate "C"));

create table provider_identities (
    provider varchar(32) not null,
    subject varchar(255) not null,
    account_id uuid not null references accounts (id),
    verified_email varchar(320),
    primary key (provider, subject),
    unique (account_id, provider)
);
