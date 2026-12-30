-- ============================================================================
-- Duka — Phase 6 backend migration (Supabase / Postgres)
-- Run ONCE in the Supabase SQL editor AFTER migration-phase5.sql.
-- Idempotent and additive.
--
-- Adds short-lived typing indicators for team chat and customer chat threads.
-- The app ignores a missing table and falls back to read receipts only.
-- ============================================================================

create table if not exists public.chat_typing (
    shop_id      text not null,
    thread_key   text not null,
    user_id      bigint not null,
    display_name text not null default '',
    expires_at   bigint not null,
    primary key (shop_id, thread_key, user_id)
);
create index if not exists idx_chat_typing_expiry on public.chat_typing (expires_at);

alter table public.chat_typing enable row level security;

drop policy if exists "chat typing read" on public.chat_typing;
drop policy if exists "chat typing write" on public.chat_typing;
drop policy if exists "chat typing update" on public.chat_typing;
drop policy if exists "chat typing delete" on public.chat_typing;

create or replace function public.duka_is_chat_participant(p_shop_id text, p_thread_key text)
returns boolean
language sql
security definer
stable
set search_path = public
as $$
    select coalesce(
        public.duka_is_shop_member(p_shop_id)
        or exists (
            select 1 from public.messages m
            where m.shop_id = p_shop_id
              and m.conversation_id = p_thread_key
              and m.client_user_id::text = public.duka_header('x-duka-user-id')
        )
        or exists (
            select 1 from public.team_messages tm
            where tm.shop_id = p_shop_id
              and tm.thread_key = p_thread_key
              and (
                  tm.thread_key = 'team'
                  or tm.sender_user_id::text = public.duka_header('x-duka-user-id')
                  or tm.recipient_user_id::text = public.duka_header('x-duka-user-id')
              )
        ),
        false
    );
$$;

revoke all on function public.duka_is_chat_participant(text, text) from public;
grant execute on function public.duka_is_chat_participant(text, text) to anon, authenticated;

create policy "chat typing read"
    on public.chat_typing for select
    using (public.duka_is_chat_participant(shop_id, thread_key));

create policy "chat typing write"
    on public.chat_typing for insert
    with check (
        public.duka_is_chat_participant(shop_id, thread_key)
        and (user_id::text = public.duka_header('x-duka-user-id') or public.duka_header('x-duka-user-id') is null)
    );

create policy "chat typing update"
    on public.chat_typing for update
    using (public.duka_is_chat_participant(shop_id, thread_key))
    with check (public.duka_is_chat_participant(shop_id, thread_key));

create policy "chat typing delete"
    on public.chat_typing for delete
    using (public.duka_is_chat_participant(shop_id, thread_key));

do $$
begin
    begin alter publication supabase_realtime add table public.chat_typing; exception when duplicate_object then null; end;
end $$;
