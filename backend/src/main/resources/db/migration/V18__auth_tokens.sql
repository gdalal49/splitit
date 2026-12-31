create table auth_tokens (
    id uuid primary key,
    account_id uuid not null references accounts (id) on delete cascade,
    purpose varchar(32) not null check (purpose in ('EMAIL_VERIFICATION', 'PASSWORD_RESET')),
    email varchar(320) not null,
    token_hash bytea not null unique,
    expires_at timestamptz not null,
    consumed_at timestamptz,
    created_at timestamptz not null default current_timestamp
);

create index auth_tokens_active_account_purpose_idx
    on auth_tokens (account_id, purpose)
    where consumed_at is null;

create index auth_tokens_expires_at_idx on auth_tokens (expires_at);
