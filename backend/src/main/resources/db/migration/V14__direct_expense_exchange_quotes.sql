insert into expense_contexts (id, group_id)
select distinct group_id, group_id from exchange_quotes
on conflict (id) do nothing;

alter table exchange_quotes drop constraint exchange_quotes_group_id_fkey;
alter table exchange_quotes rename column group_id to context_id;
alter table exchange_quotes add constraint exchange_quotes_context_fkey
    foreign key (context_id) references expense_contexts (id);
