-- Switchable Payment Gateway Config (FamPay Primary, Navi UPI Backup)
-- Safe, idempotent migration for Crazy E-Books

create table if not exists public.payment_settings (
  id integer primary key check (id = 1),
  active_gateway text not null default 'fampay' check (active_gateway in ('fampay', 'navi')),
  navi_upi_id text not null default 'akki2009@naviaxis',
  navi_payee_name text not null default 'Akash',
  updated_at timestamptz not null default now()
);

insert into public.payment_settings (id, active_gateway, navi_upi_id, navi_payee_name)
values (1, 'fampay', 'akki2009@naviaxis', 'Akash')
on conflict (id) do nothing;

alter table public.payment_settings enable row level security;
grant select on public.payment_settings to anon, authenticated;
grant update on public.payment_settings to authenticated;

drop policy if exists "payment_settings_public_read" on public.payment_settings;
create policy "payment_settings_public_read"
  on public.payment_settings for select
  to anon, authenticated
  using (true);

drop policy if exists "payment_settings_admin_update" on public.payment_settings;
create policy "payment_settings_admin_update"
  on public.payment_settings for update
  to authenticated
  using (lower(coalesce(auth.jwt() ->> 'email', '')) = 'crazyebooks.official@gmail.com')
  with check (lower(coalesce(auth.jwt() ->> 'email', '')) = 'crazyebooks.official@gmail.com');
