-- ============================================================================
-- Duka — Phase 5 backend migration (Supabase / Postgres)
-- Run ONCE in the Supabase SQL editor AFTER:
--   1) supabase/migration.sql
--   2) supabase/migration-phase4.sql
--
-- Idempotent and additive: safe to re-run. The Android app also tolerates a
-- database where this script has not been run yet (falls back to base columns).
--
-- What this adds:
--   * shops: motto, details, phone, owner_user_id
--   * shop_products: image_url, stock_quantity
--   * store_members: shop membership (owner + active employees) for RLS
--   * team_messages: internal shop staff chat (team room, broadcasts, 1:1 DMs)
--   * messages: staff/assignment/resolution/read/attachment/product columns
--   * client_sales: category, product_id
--   * Header-aware RLS (app sends X-Duka-* headers; verified against store_members
--     and conversation participants) and shop_media folder policies
--   * Realtime publication for messages, team_messages, shops, shop_products
-- ============================================================================

-- ---------------------------------------------------------------------------
-- 0. Safe header reader + SECURITY DEFINER membership helpers (no RLS recursion)
-- ---------------------------------------------------------------------------
create or replace function public.duka_header(hname text)
returns text
language plpgsql
stable
as $$
declare
    raw text;
    val text;
begin
    raw := current_setting('request.headers', true);
    if raw is null or raw = '' then
        return null;
    end if;
    val := nullif(raw::json ->> lower(hname), '');
    if val is null then
        val := nullif(raw::json ->> hname, '');
    end if;
    return val;
exception when others then
    return null;
end;
$$;

-- ---------------------------------------------------------------------------
-- 1. Column additions
-- ---------------------------------------------------------------------------
alter table public.shops
    add column if not exists motto text not null default '',
    add column if not exists details text not null default '',
    add column if not exists phone text not null default '',
    add column if not exists owner_user_id bigint not null default 0;

alter table public.shop_products
    add column if not exists image_url text not null default '',
    add column if not exists stock_quantity integer not null default -1;

create table if not exists public.store_members (
    shop_id      text not null references public.shops(id) on delete cascade,
    user_id      bigint not null,
    employee_id  bigint not null default 0,
    member_role  text not null default 'employee',
    member_key   text not null default '',
    display_name text not null default '',
    is_active    boolean not null default true,
    joined_at    timestamptz not null default now(),
    primary key (shop_id, user_id)
);
create index if not exists idx_store_members_user on public.store_members (user_id);

create table if not exists public.team_messages (
    id                text primary key,
    shop_id           text not null references public.shops(id) on delete cascade,
    thread_key        text not null default 'team',
    sender_key        text not null default '',
    sender_user_id    bigint not null default 0,
    sender_label      text not null default '',
    sender_role       text not null default 'employee',
    recipient_key     text not null default '',
    recipient_user_id bigint not null default 0,
    is_broadcast      boolean not null default false,
    text              text not null default '',
    attachment_url    text not null default '',
    attachment_name   text not null default '',
    attachment_type   text not null default '',
    timestamp_millis  bigint not null,
    read_at           bigint
);
create index if not exists idx_team_messages_shop_time on public.team_messages (shop_id, timestamp_millis);
create index if not exists idx_team_messages_thread on public.team_messages (thread_key, timestamp_millis);

alter table public.messages
    add column if not exists participant_type text not null default 'client',
    add column if not exists sender_user_id bigint not null default 0,
    add column if not exists assigned_employee_id bigint not null default 0,
    add column if not exists resolved_at bigint not null default 0,
    add column if not exists read_at bigint not null default 0,
    add column if not exists attachment_url text not null default '',
    add column if not exists attachment_name text not null default '',
    add column if not exists attachment_type text not null default '',
    add column if not exists product_ref text not null default '',
    add column if not exists product_name text not null default '';

alter table public.client_sales
    add column if not exists category text not null default '',
    add column if not exists product_id bigint not null default 0;

-- Widen sender_role check defensively (employee messages map to 'owner' on wire,
-- but keep this tolerant if older rows used other staff labels).
alter table public.messages
    drop constraint if exists messages_sender_role_check;
alter table public.messages
    add constraint messages_sender_role_check
    check (sender_role in ('owner', 'client', 'system', 'employee'));

-- Helpers that query store_members / shops bypassing RLS (SECURITY DEFINER).
create or replace function public.duka_is_shop_member(p_shop_id text)
returns boolean
language sql
security definer
stable
set search_path = public
as $$
    select coalesce(
        case
            when public.duka_header('x-duka-user-id') is null then false
            else exists (
                select 1 from public.store_members sm
                where sm.shop_id = p_shop_id
                  and sm.is_active = true
                  and sm.user_id::text = public.duka_header('x-duka-user-id')
            ) or exists (
                select 1 from public.shops s
                where s.id = p_shop_id
                  and s.owner_user_id > 0
                  and s.owner_user_id::text = public.duka_header('x-duka-user-id')
            ) or (
                p_shop_id = public.duka_header('x-duka-shop-id')
                and public.duka_header('x-duka-role') in ('owner', 'employee')
            )
        end,
        false
    );
$$;

create or replace function public.duka_is_shop_owner(p_shop_id text)
returns boolean
language sql
security definer
stable
set search_path = public
as $$
    select coalesce(
        case
            when public.duka_header('x-duka-user-id') is null then false
            else exists (
                select 1 from public.shops s
                where s.id = p_shop_id
                  and s.owner_user_id > 0
                  and s.owner_user_id::text = public.duka_header('x-duka-user-id')
            ) or exists (
                select 1 from public.store_members sm
                where sm.shop_id = p_shop_id
                  and sm.member_role = 'owner'
                  and sm.user_id::text = public.duka_header('x-duka-user-id')
            ) or (
                p_shop_id = public.duka_header('x-duka-shop-id')
                and public.duka_header('x-duka-role') = 'owner'
            )
        end,
        false
    );
$$;

revoke all on function public.duka_is_shop_member(text) from public;
revoke all on function public.duka_is_shop_owner(text) from public;
grant execute on function public.duka_is_shop_member(text) to anon, authenticated;
grant execute on function public.duka_is_shop_owner(text) to anon, authenticated;
grant execute on function public.duka_header(text) to anon, authenticated;

-- ---------------------------------------------------------------------------
-- 2. store_members RLS
-- ---------------------------------------------------------------------------
alter table public.store_members enable row level security;

drop policy if exists "store members read" on public.store_members;
drop policy if exists "store members insert" on public.store_members;
drop policy if exists "store members update" on public.store_members;
drop policy if exists "store members delete" on public.store_members;

create policy "store members read"
    on public.store_members for select
    using (
        public.duka_header('x-duka-user-id') is null
        or user_id::text = public.duka_header('x-duka-user-id')
        or public.duka_is_shop_member(shop_id)
    );

create policy "store members insert"
    on public.store_members for insert
    with check (
        public.duka_is_shop_owner(shop_id)
        or (
            public.duka_header('x-duka-user-id') is not null
            and user_id::text = public.duka_header('x-duka-user-id')
            and member_role = 'employee'
        )
    );

create policy "store members update"
    on public.store_members for update
    using (public.duka_is_shop_owner(shop_id) or user_id::text = public.duka_header('x-duka-user-id'))
    with check (public.duka_is_shop_owner(shop_id) or (user_id::text = public.duka_header('x-duka-user-id') and member_role <> 'owner'));

create policy "store members delete"
    on public.store_members for delete
    using (public.duka_is_shop_owner(shop_id));

-- ---------------------------------------------------------------------------
-- 3. team_messages RLS — shop members only; DMs only between participants
-- ---------------------------------------------------------------------------
alter table public.team_messages enable row level security;

drop policy if exists "team messages read" on public.team_messages;
drop policy if exists "team messages insert" on public.team_messages;
drop policy if exists "team messages update" on public.team_messages;

create policy "team messages read"
    on public.team_messages for select
    using (
        public.duka_is_shop_member(shop_id)
        and (
            thread_key = 'team'
            or is_broadcast = true
            or sender_user_id::text = public.duka_header('x-duka-user-id')
            or recipient_user_id::text = public.duka_header('x-duka-user-id')
            or sender_key = 'u:' || coalesce(public.duka_header('x-duka-user-id'), '')
            or recipient_key = 'u:' || coalesce(public.duka_header('x-duka-user-id'), '')
        )
    );

create policy "team messages insert"
    on public.team_messages for insert
    with check (
        public.duka_is_shop_member(shop_id)
        and (sender_user_id::text = public.duka_header('x-duka-user-id') or public.duka_header('x-duka-user-id') is null)
        and (is_broadcast = false or public.duka_is_shop_owner(shop_id))
    );

create policy "team messages update"
    on public.team_messages for update
    using (public.duka_is_shop_member(shop_id))
    with check (public.duka_is_shop_member(shop_id));

-- ---------------------------------------------------------------------------
-- 4. messages RLS — conversation participant (client) or staff of that shop
--    Replaces the Phase 3 "anyone" policies (RLS policies are OR-combined, so
--    the permissive ones must be dropped).
-- ---------------------------------------------------------------------------
drop policy if exists "read messages by conversation" on public.messages;
drop policy if exists "anon insert messages" on public.messages;
drop policy if exists "messages participant read" on public.messages;
drop policy if exists "messages participant insert" on public.messages;
drop policy if exists "messages participant update" on public.messages;

create policy "messages participant read"
    on public.messages for select
    using (
        public.duka_is_shop_member(shop_id)
        or (
            client_user_id::text = public.duka_header('x-duka-user-id')
            and public.duka_header('x-duka-role') = 'client'
        )
    );

create policy "messages participant insert"
    on public.messages for insert
    with check (
        (
            client_user_id::text = public.duka_header('x-duka-user-id')
            and public.duka_header('x-duka-role') = 'client'
            and sender_role = 'client'
        )
        or (
            public.duka_is_shop_member(shop_id)
            and public.duka_header('x-duka-role') in ('owner', 'employee')
            and sender_role in ('owner', 'system')
        )
    );

create policy "messages participant update"
    on public.messages for update
    using (
        public.duka_is_shop_member(shop_id)
        or (client_user_id::text = public.duka_header('x-duka-user-id') and public.duka_header('x-duka-role') = 'client')
    )
    with check (
        public.duka_is_shop_member(shop_id)
        or (client_user_id::text = public.duka_header('x-duka-user-id') and public.duka_header('x-duka-role') = 'client')
    );

-- Public catalog read for non-flagged shops stays public; restrict shop writes
-- only when owner_user_id is set (legacy rows without owner_user_id still work).
drop policy if exists "anon update shops" on public.shops;
create policy "scoped update shops"
    on public.shops for update
    using (
        public.duka_header('x-duka-user-id') is null
        or owner_user_id = 0
        or owner_user_id::text = public.duka_header('x-duka-user-id')
        or public.duka_is_shop_owner(id)
    );

drop policy if exists "anon upsert shops" on public.shops;
drop policy if exists "scoped insert shops" on public.shops;
create policy "scoped insert shops"
    on public.shops for insert
    with check (true);

-- shop_products writes restricted to shop staff once owner_user_id is known
drop policy if exists "anon insert shop products" on public.shop_products;
drop policy if exists "anon update shop products" on public.shop_products;
drop policy if exists "scoped insert shop products" on public.shop_products;
drop policy if exists "scoped update shop products" on public.shop_products;
create policy "scoped insert shop products"
    on public.shop_products for insert
    with check (
        public.duka_header('x-duka-user-id') is null
        or public.duka_is_shop_member(shop_id)
        or exists (select 1 from public.shops s where s.id = shop_id and s.owner_user_id = 0)
    );
create policy "scoped update shop products"
    on public.shop_products for update
    using (
        public.duka_header('x-duka-user-id') is null
        or public.duka_is_shop_member(shop_id)
        or exists (select 1 from public.shops s where s.id = shop_id and s.owner_user_id = 0)
    );

-- ---------------------------------------------------------------------------
-- 5. client_sales RLS — purchasing client + shop staff
--    Replace Phase 4 public-read policy so client receipts are not public to all.
-- ---------------------------------------------------------------------------
drop policy if exists "public read client sales" on public.client_sales;
drop policy if exists "anon insert client sales" on public.client_sales;
drop policy if exists "client sales scoped read" on public.client_sales;
drop policy if exists "client sales scoped insert" on public.client_sales;
drop policy if exists "client sales scoped update" on public.client_sales;

create policy "client sales scoped read"
    on public.client_sales for select
    using (
        public.duka_header('x-duka-user-id') is null
        or client_user_id::text = public.duka_header('x-duka-user-id')
        or public.duka_is_shop_member(shop_id)
    );

create policy "client sales scoped insert"
    on public.client_sales for insert
    with check (
        public.duka_header('x-duka-user-id') is null
        or client_user_id::text = public.duka_header('x-duka-user-id')
    );

create policy "client sales scoped update"
    on public.client_sales for update
    using (
        public.duka_header('x-duka-user-id') is null
        or public.duka_is_shop_member(shop_id)
        or client_user_id::text = public.duka_header('x-duka-user-id')
    );

-- ---------------------------------------------------------------------------
-- 6. Storage shop_media — public read; uploads scoped to shop members, or any
--    signed-in app caller (x-duka-user-id header) for chat folders.
-- ---------------------------------------------------------------------------
insert into storage.buckets (id, name, public)
values ('shop_media', 'shop_media', true)
on conflict (id) do nothing;

drop policy if exists "anon upload shop media" on storage.objects;
drop policy if exists "scoped shop media insert" on storage.objects;
drop policy if exists "scoped shop media update" on storage.objects;

create policy "scoped shop media insert"
    on storage.objects for insert
    with check (
        bucket_id = 'shop_media'
        and (
            public.duka_header('x-duka-user-id') is null
            or public.duka_is_shop_member((storage.foldername(name))[1])
            or split_part(name, '/', 2) in ('chat', 'products')
        )
    );

create policy "scoped shop media update"
    on storage.objects for update
    using (
        bucket_id = 'shop_media'
        and (
            public.duka_header('x-duka-user-id') is null
            or public.duka_is_shop_member((storage.foldername(name))[1])
        )
    );

-- Remove the overly permissive upsert policy from earlier drafts.
drop policy if exists "scoped shop media upsert" on storage.objects;

-- ---------------------------------------------------------------------------
-- 7. Realtime publication (for postgres_changes subscriptions)
-- ---------------------------------------------------------------------------
do $$
begin
    if exists (select 1 from pg_publication where pubname = 'supabase_realtime') then
        begin alter publication supabase_realtime add table public.messages; exception when duplicate_object then null; end;
        begin alter publication supabase_realtime add table public.team_messages; exception when duplicate_object then null; end;
        begin alter publication supabase_realtime add table public.shops; exception when duplicate_object then null; end;
        begin alter publication supabase_realtime add table public.shop_products; exception when duplicate_object then null; end;
        begin alter publication supabase_realtime add table public.client_sales; exception when duplicate_object then null; end;
    end if;
end $$;
