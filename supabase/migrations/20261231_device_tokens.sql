-- 1.6.7: push notification tokens for the admin app.
-- One row per installed phone. The app writes its own row; the order-push edge function reads all
-- of them with the service role and sends the FCM message.
create table if not exists public.device_tokens (
  token       text primary key,
  admin_email text not null,
  platform    text not null default 'android',
  app_version text,
  updated_at  timestamptz not null default now()
);

alter table public.device_tokens enable row level security;

drop policy if exists device_tokens_admin_insert on public.device_tokens;
create policy device_tokens_admin_insert on public.device_tokens
  for insert to authenticated
  with check (lower(coalesce(auth.jwt() ->> 'email', '')) = lower(admin_email));

drop policy if exists device_tokens_admin_update on public.device_tokens;
create policy device_tokens_admin_update on public.device_tokens
  for update to authenticated
  using (lower(coalesce(auth.jwt() ->> 'email', '')) = lower(admin_email))
  with check (lower(coalesce(auth.jwt() ->> 'email', '')) = lower(admin_email));

comment on table public.device_tokens is 'FCM tokens for the Crazy E-Books admin app (1.6.7+)';
