-- Personal AI Agent System — Supabase schema
-- Run this file in Supabase SQL Editor.
-- Secrets are never stored here.

create extension if not exists pgcrypto;

create table if not exists public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  display_name text,
  two_factor_enabled boolean not null default true,
  emergency_stop boolean not null default false,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.two_factor_challenges (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  code_hash text not null,
  purpose text not null default 'login' check (purpose in ('login','sensitive_action')),
  expires_at timestamptz not null,
  attempts smallint not null default 0 check (attempts between 0 and 10),
  consumed_at timestamptz,
  created_at timestamptz not null default now()
);

create index if not exists two_factor_challenges_user_idx
  on public.two_factor_challenges(user_id, created_at desc);

create table if not exists public.tasks (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  task_type text not null default 'agent',
  prompt text not null check (char_length(prompt) between 1 and 50000),
  status text not null default 'queued'
    check (status in ('queued','running','awaiting_approval','completed','failed','cancelled')),
  approval_required boolean not null default true,
  approval_status text not null default 'pending'
    check (approval_status in ('not_required','pending','approved','rejected')),
  result jsonb,
  error_message text,
  metadata jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now(),
  started_at timestamptz,
  finished_at timestamptz,
  updated_at timestamptz not null default now()
);

create index if not exists tasks_user_status_idx on public.tasks(user_id, status, created_at desc);

create table if not exists public.task_messages (
  id uuid primary key default gen_random_uuid(),
  task_id uuid not null references public.tasks(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  role text not null check (role in ('user','agent','system','approval')),
  body text not null check (char_length(body) between 1 and 50000),
  metadata jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);

create index if not exists task_messages_task_idx on public.task_messages(task_id, created_at);

create or replace function public.handle_new_user()
returns trigger language plpgsql security definer set search_path = public
as $$
begin
  insert into public.profiles (id) values (new.id)
  on conflict (id) do nothing;
  return new;
end;
$$;

drop trigger if exists on_auth_user_created on auth.users;
create trigger on_auth_user_created
after insert on auth.users
for each row execute procedure public.handle_new_user();

create or replace function public.touch_updated_at()
returns trigger language plpgsql
as $$
begin
  new.updated_at = now();
  return new;
end;
$$;

drop trigger if exists profiles_touch_updated_at on public.profiles;
create trigger profiles_touch_updated_at before update on public.profiles
for each row execute procedure public.touch_updated_at();

drop trigger if exists tasks_touch_updated_at on public.tasks;
create trigger tasks_touch_updated_at before update on public.tasks
for each row execute procedure public.touch_updated_at();

alter table public.profiles enable row level security;
alter table public.two_factor_challenges enable row level security;
alter table public.tasks enable row level security;
alter table public.task_messages enable row level security;

drop policy if exists profiles_self_select on public.profiles;
create policy profiles_self_select on public.profiles for select using (auth.uid() = id);
drop policy if exists profiles_self_update on public.profiles;
create policy profiles_self_update on public.profiles for update using (auth.uid() = id) with check (auth.uid() = id);

drop policy if exists two_factor_self_select on public.two_factor_challenges;
create policy two_factor_self_select on public.two_factor_challenges for select using (auth.uid() = user_id);
-- Challenge creation/verification should be performed by a trusted Edge Function or server.

drop policy if exists tasks_self_all on public.tasks;
create policy tasks_self_all on public.tasks for all using (auth.uid() = user_id) with check (auth.uid() = user_id);

drop policy if exists task_messages_self_all on public.task_messages;
create policy task_messages_self_all on public.task_messages for all
using (auth.uid() = user_id)
with check (auth.uid() = user_id);

-- Realtime publication for client status updates; safe to run repeatedly.
do $$
begin
  if not exists (
    select 1 from pg_publication_tables
    where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'tasks'
  ) then
    alter publication supabase_realtime add table public.tasks;
  end if;
  if not exists (
    select 1 from pg_publication_tables
    where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'task_messages'
  ) then
    alter publication supabase_realtime add table public.task_messages;
  end if;
end $$;

insert into storage.buckets (id, name, public)
values ('apk-builds', 'apk-builds', false)
on conflict (id) do update set public = false;

-- Files must be stored under a user UUID prefix: <auth.uid()>/<filename>
drop policy if exists apk_builds_select_own on storage.objects;
create policy apk_builds_select_own on storage.objects for select
using (bucket_id = 'apk-builds' and (storage.foldername(name))[1] = auth.uid()::text);

drop policy if exists apk_builds_insert_own on storage.objects;
create policy apk_builds_insert_own on storage.objects for insert
with check (bucket_id = 'apk-builds' and (storage.foldername(name))[1] = auth.uid()::text);

drop policy if exists apk_builds_delete_own on storage.objects;
create policy apk_builds_delete_own on storage.objects for delete
using (bucket_id = 'apk-builds' and (storage.foldername(name))[1] = auth.uid()::text);
