alter table group_participants drop constraint group_participant_identity;
alter table group_participants drop column hidden;
alter table group_participants add constraint group_participant_identity check (
    (account_id is not null and role is not null)
    or (account_id is null and role is null and guest_name is not null)
);
