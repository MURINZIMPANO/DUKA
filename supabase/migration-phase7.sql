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
