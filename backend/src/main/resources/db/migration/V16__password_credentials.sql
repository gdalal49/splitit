create table password_credentials (
    account_id uuid primary key references accounts (id),
    email varchar(320) not null,
    password_hash varchar(255) not null,
    email_verified boolean not null default false,
    created_at timestamptz not null default current_timestamp
);

create unique index password_credentials_email_lower_key on password_credentials (lower(email collate "C"));
