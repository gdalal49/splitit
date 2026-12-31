alter table group_participants add column account_linked_at timestamptz;

alter table group_invitations alter column recipient_id drop not null;
alter table group_invitations add column recipient_email varchar(320);
alter table group_invitations add column guest_id uuid;
alter table group_invitations add column token_digest bytea;
alter table group_invitations add column expires_at timestamptz;
alter table group_invitations add constraint group_invitation_guest_fk
    foreign key (group_id, guest_id) references group_participants (group_id, id);
alter table group_invitations drop constraint group_invitations_status_check;
alter table group_invitations add constraint group_invitations_status_check
    check (status in ('PENDING', 'ACCEPTED', 'DECLINED', 'REVOKED', 'EXPIRED'));
alter table group_invitations add constraint group_invitation_target_check check (
    (recipient_id is not null and recipient_email is null and guest_id is null and token_digest is null and expires_at is null)
    or (recipient_id is null and recipient_email is not null and guest_id is not null and token_digest is not null and expires_at is not null)
);

create unique index group_invitations_claim_token on group_invitations (token_digest) where token_digest is not null;
create unique index group_invitations_pending_guest on group_invitations (group_id, guest_id)
    where status = 'PENDING' and guest_id is not null;
create unique index group_invitations_pending_email on group_invitations (group_id, lower(recipient_email collate "C"))
    where status = 'PENDING' and recipient_email is not null;
