begin;
create temporary table requested_demo_link (slot text, username text);
insert into requested_demo_link values (:'slot', :'username');

do $$
declare
    chosen_slot text;
    chosen_user text;
    prior uuid;
    dummy uuid;
    real_account uuid;
begin
    if current_database() <> 'splitit_demo' then
        raise exception 'Linking is only available in the splitit_demo database';
    end if;
    select slot, username into strict chosen_slot, chosen_user from requested_demo_link;
    -- Serialize linking even when different slots are selected concurrently.
    lock table demo_account_slots in exclusive mode;
    select dummy_id, linked_id into dummy, prior from demo_account_slots where slot = upper(chosen_slot) collate "C";
    if dummy is null then raise exception 'Use demo slot A, B or C'; end if;
    select a.id into real_account from accounts a join provider_identities i on i.account_id = a.id
        where lower(a.username collate "C") = lower(chosen_user collate "C")
          and i.provider = 'google' and i.verified_email is not null;
    if real_account is null then
        raise exception 'Sign in with a verified Google account and save its unique username first';
    end if;
    if prior = real_account then return; end if;
    if prior is not null or exists (select from demo_account_slots where linked_id = real_account) then
        raise exception 'That account or slot is already linked. Each slot requires a separate Google account';
    end if;
    update group_participants set account_id = real_account, account_linked_at = current_timestamp, version = version + 1
        where account_id = dummy;
    update demo_account_slots set linked_id = real_account where slot = upper(chosen_slot) collate "C";
end $$;
commit;
select 'Demo slot ' || upper(:'slot') || ' is linked.' as result;
