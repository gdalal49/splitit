alter table accounts
    add column platform_admin boolean not null default false,
    add column suspended_at timestamptz,
    add column suspended_reason varchar(500);

create table abuse_reports (
    id uuid primary key,
    reporter_account_id uuid not null references accounts (id),
    target_account_id uuid references accounts (id),
    category varchar(32) not null check (category in ('SPAM', 'HARASSMENT', 'IMPERSONATION', 'OTHER')),
    summary varchar(1000) not null,
    status varchar(16) not null default 'OPEN' check (status in ('OPEN', 'RESOLVED', 'DISMISSED')),
    resolution_note varchar(500),
    resolved_by uuid references accounts (id),
    resolved_at timestamptz,
    created_at timestamptz not null default current_timestamp
);

create index abuse_reports_status_created_idx on abuse_reports (status, created_at desc);

create table admin_audit (
    id uuid primary key,
    actor_account_id uuid not null references accounts (id),
    action varchar(48) not null,
    target_account_id uuid references accounts (id),
    target_report_id uuid references abuse_reports (id),
    outcome varchar(16) not null check (outcome in ('SUCCESS', 'DENIED')),
    note varchar(500),
    occurred_at timestamptz not null default current_timestamp
);

create index admin_audit_occurred_idx on admin_audit (occurred_at desc);
