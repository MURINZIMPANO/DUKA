-- ============================================================================
-- Duka — Phase 8 backend migration (Supabase / Postgres)
-- Run ONCE in the Supabase SQL editor AFTER migration-phase7.sql.
-- Idempotent and additive: safe to re-run.
--
-- What this adds:
--   * store_members.employee_code — lets employees log in from any device
--     by looking up their code in Supabase when the local Room DB has no row.
-- ============================================================================

alter table public.store_members
    add column if not exists employee_code text not null default '';

-- Allow anon/authenticated to read store_members rows by employee_code
-- (the existing "store members read" policy already allows header-aware reads).
create index if not exists idx_store_members_code on public.store_members (employee_code);
