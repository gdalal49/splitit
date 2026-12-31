create table friend_requests (
    id uuid primary key,
    sender_id uuid not null references accounts (id),
    recipient_id uuid not null references accounts (id),
    status varchar(10) not null check (status in ('PENDING', 'ACCEPTED', 'DECLINED')),
    created_at timestamptz not null default current_timestamp,
    responded_at timestamptz,
    check (sender_id <> recipient_id),
    check ((status = 'PENDING') = (responded_at is null))
);

create unique index friend_requests_live_pair on friend_requests
    (least(sender_id, recipient_id), greatest(sender_id, recipient_id)) where status in ('PENDING', 'ACCEPTED');
create index friend_requests_sender on friend_requests (sender_id, created_at);
create index friend_requests_recipient on friend_requests (recipient_id, created_at);
