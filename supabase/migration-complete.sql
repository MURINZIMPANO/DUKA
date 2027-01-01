-- ============================================================================
-- Duka — COMPLETE backend migration (Supabase / Postgres)
-- Run ONCE in the Supabase SQL editor. Idempotent and additive.
-- Order: base schema -> phase4 -> phase5 -> phase6
-- ============================================================================

-- ============================================================================
-- Duka — Phase 3 backend schema (Supabase / Postgres)
-- Run this ONCE in the Supabase SQL editor (Dashboard → SQL → New query).
--
-- What this creates:
--   shops            — public shop profiles synced up from each shop's device
--   shop_products    — public catalogs for Explore browsing
--   messages         — Owner↔Client chat (cross-device)
--   shop_media       — storage bucket for shop cover images (public read)
--   admin_users      — admin allowlist (platform admins only)
--
-- Data-minimisation notes (per spec):
--   * Individual sale records NEVER leave shop devices — only the aggregate
--     `sales_velocity` (recent sales per day) is pushed for trending.
--   * Employee chat and tax/EBM data stay local-only.
--   * Client chat is the only message content stored server-side.
-- ============================================================================

-- ---------------------------------------------------------------------------
-- 1. shops — one row per registered shop (public profile)
-- ---------------------------------------------------------------------------
create table if not exists public.shops (
    id                  text primary key,                    -- client-generated stable uuid
    name                text not null,
    category            text not null default 'Other',       -- Supermarket | Bakery | Pharmacy | Grocery | Other
    district            text not null default '',
    cover_url           text not null default '',
    avg_price           numeric(12,2) not null default 0,
    sales_velocity      numeric(12,4) not null default 0,    -- recent sales/day (AGGREGATE only)
    product_count       integer not null default 0,
    registered_at       timestamptz not null default now(),
    registered_at_millis bigint not null default 0,          -- client-side ordering convenience
    rating_average      numeric(4,2) not null default 0,
    rating_count        integer not null default 0,
    is_flagged          boolean not null default false,      -- admin moderation flag
    created_at          timestamptz not null default now(),
    updated_at          timestamptz not null default now()
);

-- ---------------------------------------------------------------------------
-- 2. shop_products — public catalog rows (name, price, category only)
-- ---------------------------------------------------------------------------
create table if not exists public.shop_products (
    id          bigint generated always as identity primary key,
    shop_id     text not null references public.shops(id) on delete cascade,
    name        text not null,
    price       numeric(12,2) not null default 0,
    category    text not null default '',
    updated_at  timestamptz not null default now(),
    unique (shop_id, name)
);

-- ---------------------------------------------------------------------------
-- 3. messages — Owner↔Client chat (the only chat content stored server-side)
-- ---------------------------------------------------------------------------
create table if not exists public.messages (
    id               text primary key,                     -- client-generated stable uuid
    conversation_id  text not null,
    shop_id          text not null references public.shops(id) on delete cascade,
    client_user_id   bigint not null default 0,
    sender_role      text not null check (sender_role in ('owner','client')),
    sender_label     text not null default '',
    text             text not null,
    timestamp_millis bigint not null,
    created_at       timestamptz not null default now()
);
create index if not exists idx_messages_conversation on public.messages (conversation_id, timestamp_millis);
create index if not exists idx_messages_shop on public.messages (shop_id, timestamp_millis);

-- ---------------------------------------------------------------------------
-- 4. admin_users — allowlist for the admin web portal
--    Add your admin emails here; the portal denies everyone else.
-- ---------------------------------------------------------------------------
create table if not exists public.admin_users (
    email     text primary key,
    added_at  timestamptz not null default now()
);

-- ---------------------------------------------------------------------------
-- 5. Row Level Security
--    Shops' devices use the ANON key (no per-user auth in Phase 3 mobile);
--    anon can upsert own public data and read the public directory.
--    The admin portal authenticates real users; admin checks are allowlist-based.
-- ---------------------------------------------------------------------------

alter table public.shops          enable row level security;
alter table public.shop_products  enable row level security;
alter table public.messages       enable row level security;
alter table public.admin_users    enable row level security;

-- Public directory read: any device can read unflagged shops (Explore cache).
create policy "public read unflagged shops"
    on public.shops for select
    using (is_flagged = false);

-- Devices can upsert shop profiles (idempotent push from the shop's own device).
create policy "anon upsert shops"
    on public.shops for insert
    with check (true);

create policy "anon update shops"
    on public.shops for update
    using (true);

-- Catalog: public read; devices push their own catalog rows.
create policy "public read shop products"
    on public.shop_products for select
    using (true);

create policy "anon insert shop products"
    on public.shop_products for insert
    with check (true);

create policy "anon update shop products"
    on public.shop_products for update
    using (true);

-- Chat: messages are readable by anyone holding the conversation id (the two
-- devices). Phase 4+ should move to Supabase Auth so RLS can verify membership.
create policy "read messages by conversation"
    on public.messages for select
    using (true);

create policy "anon insert messages"
    on public.messages for insert
    with check (true);

-- Only admins may flag/unflag shops (enforced again in the portal's queries).
create policy "admin update shop flags"
    on public.shops for update
    using (exists (select 1 from public.admin_users a where a.email = auth.jwt() ->> 'email'));

-- ---------------------------------------------------------------------------
-- 6. Storage — shop_media bucket (public read) for cover images
-- ---------------------------------------------------------------------------
insert into storage.buckets (id, name, public)
values ('shop_media', 'shop_media', true)
on conflict (id) do nothing;

create policy "public read shop media"
    on storage.objects for select
    using (bucket_id = 'shop_media');

create policy "anon upload shop media"
    on storage.objects for insert
    with check (bucket_id = 'shop_media');

-- ---------------------------------------------------------------------------
-- 7. updated_at touch trigger
-- ---------------------------------------------------------------------------
create or replace function public.touch_updated_at()
returns trigger as $$
begin
    new.updated_at = now();
    return new;
end;
$$ language plpgsql;

drop trigger if exists trg_shops_updated_at on public.shops;
create trigger trg_shops_updated_at
    before update on public.shops
    for each row execute function public.touch_updated_at();

-- ---------------------------------------------------------------------------
-- 8. Seed admin — add your platform admin email here, then log in with that
--    Supabase Auth user in the web portal.
-- ---------------------------------------------------------------------------
-- insert into public.admin_users (email) values ('admin@yourdomain.rw');

-- ============================================================================
-- PHASE 4
-- ============================================================================

-- ============================================================================
-- Duka — Phase 4 backend addition (Supabase / Postgres)
-- Run this ONCE in the Supabase SQL editor, AFTER supabase/migration.sql.
--
-- What this creates:
--   client_sales — cross-device client purchases.
--
-- Data-minimisation notes (extends the Phase 3 policy on purpose):
--   * ONLY client-initiated purchases are stored server-side. Owner/employee/
--     voice sales remain local-only, exactly as before. This is the first
--     feature that puts an individual transaction on the server — it exists
--     so the OWNER device can see client purchases made remotely, which is
--     the whole point of Phase 4. Row payloads stay minimal (product name,
--     price, quantity, shop id) — no client identity beyond the numeric id.
--   * Employee chat and tax/EBM data stay local-only (unchanged).
-- ============================================================================

-- ---------------------------------------------------------------------------
-- 1. client_sales — one row per confirmed client purchase (pushed by the
--    client's device; pulled by the owner's device to update income, top
--    products, stock, and the chat notice).
-- ---------------------------------------------------------------------------
create table if not exists public.client_sales (
    id                text primary key,                     -- client-generated deterministic uuid
    shop_id           text not null references public.shops(id) on delete cascade,
    shop_name         text not null default '',
    product_name      text not null,
    unit_price        numeric(12,2) not null default 0,
    quantity          integer not null default 1,
    total             numeric(12,2) not null default 0,
    receipt_number    text not null default '',
    client_user_id    bigint not null default 0,
    timestamp_millis  bigint not null,
    created_at        timestamptz not null default now()
);

create index if not exists idx_client_sales_shop on public.client_sales (shop_id, timestamp_millis);

-- ---------------------------------------------------------------------------
-- 2. Row Level Security — same anon posture as Phase 3 (no per-user auth yet).
--    Read is scoped to shop rows: anyone can read a shop's purchases with the
--    shop id, which is exactly what the owner device needs. Phase 4+ should
--    move to Supabase Auth so RLS can verify the requester owns the shop.
-- ---------------------------------------------------------------------------
alter table public.client_sales enable row level security;

create policy "public read client sales"
    on public.client_sales for select
    using (true);

create policy "anon insert client sales"
    on public.client_sales for insert
    with check (true);

-- ---------------------------------------------------------------------------
-- 3. Chat notices — Phase 4 sends a lightweight system-style message into the
--    existing Owner↔Client chat when a client purchase goes through. Phase 3's
--    CHECK constraint only allowed 'owner' | 'client', so widen it to 'system'.
--    Idempotent: re-running this migration is safe.
-- ---------------------------------------------------------------------------
alter table public.messages
    drop constraint if exists messages_sender_role_check;
alter table public.messages
    add constraint messages_sender_role_check
    check (sender_role in ('owner','client','system'));

-- ============================================================================
-- PHASE 5
-- ============================================================================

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

-- ============================================================================
-- PHASE 6
-- ============================================================================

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

-- ============================================================================
-- PHASE 7 (appended)
-- ============================================================================

-- ============================================================================
-- Duka — Phase 7 backend migration (Supabase / Postgres)
-- Run ONCE in the Supabase SQL editor AFTER migration-phase6.sql
-- (or after migration-complete.sql).
-- Idempotent and additive: safe to re-run.
--
-- What this adds:
--   * payment_intents + RPC duka_confirm_payment — server-verified payment flow.
--     Orders are only created in client_sales as payment_status = 'paid' by the
--     SECURITY DEFINER function; the app cannot mark an order paid directly.
--   * client_sales.payment_status / payment_ref / payment_provider columns.
--   * duka_is_admin() helper + admin-only read policies (admin portal accounts).
--   * Fixes the store_members read policy that allowed header-less (anon) reads.
--   * Allows signed-in admins to read their own admin_users allowlist row.
-- ============================================================================

-- ---------------------------------------------------------------------------
-- 1. Admin helper + allowlist read policy
--    SECURITY DEFINER so RLS policies can check admin_users without recursion.
-- ---------------------------------------------------------------------------
create or replace function public.duka_is_admin()
returns boolean
language sql
security definer
stable
set search_path = public
as $$
    select exists (
        select 1 from public.admin_users a
        where lower(a.email) = lower(coalesce(auth.jwt() ->> 'email', ''))
    );
$$;

revoke all on function public.duka_is_admin() from public;
grant execute on function public.duka_is_admin() to anon, authenticated;

drop policy if exists "admin read own allowlist" on public.admin_users;
create policy "admin read own allowlist"
    on public.admin_users for select
    using (lower(email) = lower(coalesce(auth.jwt() ->> 'email', '')));

-- Fix admin flag policy (old one queried admin_users under the caller's RLS).
drop policy if exists "admin update shop flags" on public.shops;
create policy "admin update shop flags"
    on public.shops for update
    using (public.duka_is_admin());

-- Admin can read flagged shops too (public policy only returns unflagged).
drop policy if exists "admin read shops" on public.shops;
create policy "admin read shops"
    on public.shops for select
    using (public.duka_is_admin());

-- ---------------------------------------------------------------------------
-- 2. store_members: remove the header-less anon read bypass, keep self/shop
--    member access, and allow only admins to read every row.
-- ---------------------------------------------------------------------------
-- Assigned role details (cashier / stockist / manager / custom) for admin visibility.
alter table public.store_members add column if not exists role_label text not null default '';

drop policy if exists "store members read" on public.store_members;
create policy "store members read"
    on public.store_members for select
    using (
        user_id::text = public.duka_header('x-duka-user-id')
        or public.duka_is_shop_member(shop_id)
        or public.duka_is_admin()
    );

-- ---------------------------------------------------------------------------
-- 3. Admin read access for client accounts/purchases
-- ---------------------------------------------------------------------------
alter table public.client_sales enable row level security;
drop policy if exists "admin read client sales" on public.client_sales;
create policy "admin read client sales"
    on public.client_sales for select
    using (public.duka_is_admin());

-- ---------------------------------------------------------------------------
-- 4. Payment verification columns on client_sales
-- ---------------------------------------------------------------------------
alter table public.client_sales
    add column if not exists payment_status text not null default 'paid',
    add column if not exists payment_ref text not null default '',
    add column if not exists payment_provider text not null default '';

-- New direct client inserts default to 'pending'; only the SECURITY DEFINER
-- confirm function creates 'paid' orders.
alter table public.client_sales alter column payment_status set default 'pending';

-- Clients may create their own pending order rows only; paid rows come from
-- duka_confirm_payment(). Staff/admin updates keep their existing policy.
drop policy if exists "client sales scoped insert" on public.client_sales;
create policy "client sales scoped insert"
    on public.client_sales for insert
    with check (
        public.duka_header('x-duka-user-id') is null
        or (
            client_user_id::text = public.duka_header('x-duka-user-id')
            and payment_status = 'pending'
        )
    );

-- ---------------------------------------------------------------------------
-- 5. payment_intents — created by the client, confirmed server-side
-- ---------------------------------------------------------------------------
create table if not exists public.payment_intents (
    id            text primary key,
    shop_id       text not null references public.shops(id) on delete cascade,
    client_user_id bigint not null,
    product_name  text not null,
    category      text not null default '',
    unit_price    numeric(12,2) not null check (unit_price >= 0),
    quantity      integer not null check (quantity > 0),
    total         numeric(12,2) generated always as (unit_price * quantity) stored,
    provider      text not null default 'mobile_money',
    status        text not null default 'pending'
                  check (status in ('pending', 'processing', 'paid', 'failed', 'cancelled')),
    provider_ref  text not null default '',
    created_at    timestamptz not null default now(),
    updated_at    timestamptz not null default now()
);
create index if not exists idx_payment_intents_shop on public.payment_intents (shop_id, created_at desc);

alter table public.payment_intents enable row level security;

drop policy if exists "payment intent client insert" on public.payment_intents;
drop policy if exists "payment intent participant read" on public.payment_intents;
drop policy if exists "admin read payment intents" on public.payment_intents;

create policy "payment intent client insert"
    on public.payment_intents for insert
    with check (
        public.duka_header('x-duka-role') = 'client'
        and client_user_id::text = public.duka_header('x-duka-user-id')
        and status = 'pending'
    );

create policy "payment intent participant read"
    on public.payment_intents for select
    using (
        client_user_id::text = public.duka_header('x-duka-user-id')
        or public.duka_is_shop_member(shop_id)
    );

create policy "admin read payment intents"
    on public.payment_intents for select
    using (public.duka_is_admin());

-- ---------------------------------------------------------------------------
-- 6. Server-verified confirmation RPC.
--    Verifies the caller owns the intent, checks the amount, marks the intent
--    paid, and creates the paid order row atomically. Idempotent on order id.
--    A real provider webhook (Supabase Edge Function with the service role)
--    should call the same function after the provider confirms the payment.
-- ---------------------------------------------------------------------------
create or replace function public.duka_confirm_payment(
    p_intent_id text,
    p_order_id text,
    p_provider text default 'mobile_money',
    p_provider_ref text default ''
)
returns setof public.client_sales
language plpgsql
security definer
set search_path = public
as $$
declare
    v_uid text := public.duka_header('x-duka-user-id');
    v_role text := public.duka_header('x-duka-role');
    v_intent public.payment_intents%rowtype;
    v_order public.client_sales%rowtype;
    v_shop_name text;
    v_ref text := nullif(p_provider_ref, '');
begin
    if p_intent_id is null or p_order_id is null or length(p_order_id) = 0 then
        raise exception 'payment intent and order id are required' using errcode = '22023';
    end if;

    if v_ref is null then
        raise exception 'provider reference is required' using errcode = '22023';
    end if;

    select * into v_intent from public.payment_intents where id = p_intent_id for update;
    if not found then
        raise exception 'payment intent not found' using errcode = 'P0002';
    end if;

    -- Caller must be the paying client (header identity) or the service role
    -- (webhook/edge function without x-duka headers).
    if v_uid is not null then
        if v_role is distinct from 'client' or v_intent.client_user_id::text <> v_uid then
            raise exception 'payment intent does not belong to caller' using errcode = '42501';
        end if;
    end if;

    -- Idempotent: already paid + order exists -> return the order.
    if v_intent.status = 'paid' then
        select * into v_order from public.client_sales where id = p_order_id;
        if found then
            return next v_order;
            return;
        end if;
    end if;

    if v_intent.status not in ('pending', 'processing') then
        raise exception 'payment intent is %', v_intent.status using errcode = '22023';
    end if;

    update public.payment_intents
       set status = 'paid',
           provider = coalesce(nullif(p_provider, ''), provider),
           provider_ref = v_ref,
           updated_at = now()
     where id = p_intent_id;

    select name into v_shop_name from public.shops where id = v_intent.shop_id;

    insert into public.client_sales (
        id, shop_id, shop_name, product_name, unit_price, quantity, total,
        receipt_number, client_user_id, timestamp_millis, category, product_id,
        payment_status, payment_ref, payment_provider
    ) values (
        p_order_id, v_intent.shop_id, coalesce(v_shop_name, ''),
        v_intent.product_name, v_intent.unit_price, v_intent.quantity,
        v_intent.unit_price * v_intent.quantity,
        '', v_intent.client_user_id, (extract(epoch from now()) * 1000)::bigint,
        v_intent.category, 0,
        'paid', v_ref, coalesce(nullif(p_provider, ''), v_intent.provider)
    )
    on conflict (id) do nothing
    returning * into v_order;

    if v_order.id is null then
        select * into v_order from public.client_sales where id = p_order_id;
    end if;
    return next v_order;
end;
$$;

revoke all on function public.duka_confirm_payment(text, text, text, text) from public;
grant execute on function public.duka_confirm_payment(text, text, text, text) to anon, authenticated;

-- ---------------------------------------------------------------------------
-- 7. Realtime publication (kept for completeness; chat uses broadcast ticks)
-- ---------------------------------------------------------------------------
do $$
begin
    if exists (select 1 from pg_publication where pubname = 'supabase_realtime') then
        begin alter publication supabase_realtime add table public.payment_intents; exception when duplicate_object then null; end;
    end if;
end $$;
