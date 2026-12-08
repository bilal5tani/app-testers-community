-- 0024_tester_status.sql
-- Adds the public.tester_status table for explicit 'Installed' / 'Not Installed' / 'Pending'
-- verification tracked from PackageManager on testers' devices, synced with app_testers and Realtime.
-- Safe to run multiple times.

create table if not exists public.tester_status (
  id                     uuid primary key default gen_random_uuid(),
  app_id                 uuid not null references public.apps (id) on delete cascade,
  tester_id              uuid not null references public.profiles (id) on delete cascade,
  package_name           text not null,
  install_state          text not null default 'Pending'
                           check (install_state in ('Pending', 'Installed', 'Not Installed')),
  installed_version_name text,
  installed_version_code bigint,
  verified_at            timestamptz,
  created_at             timestamptz not null default now(),
  updated_at             timestamptz not null default now(),
  constraint tester_status_unique unique (app_id, tester_id)
);

create index if not exists tester_status_app_idx on public.tester_status (app_id, install_state);

drop trigger if exists trg_tester_status_updated on public.tester_status;
create trigger trg_tester_status_updated
  before update on public.tester_status
  for each row execute function public.set_updated_at();

-- Keep app_testers.installed_verified synced whenever tester_status changes
create or replace function public.trg_fn_sync_tester_status_to_enrollment()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  update public.app_testers e
     set installed_verified = (new.install_state = 'Installed'),
         installed_at = case
           when new.install_state = 'Installed' then coalesce(e.installed_at, new.verified_at, now())
           else e.installed_at
         end
   where e.app_id = new.app_id
     and e.tester_id = new.tester_id
     and e.status in ('joined', 'completed');
  return new;
end;
$$;

drop trigger if exists trg_tester_status_sync_enrollment on public.tester_status;
create trigger trg_tester_status_sync_enrollment
  after insert or update of install_state on public.tester_status
  for each row execute function public.trg_fn_sync_tester_status_to_enrollment();

-- Also sync tester_status when rpc_report_install_status is invoked
create or replace function public.rpc_report_install_status(
  p_app_id uuid,
  p_installed boolean default true,
  p_opened boolean default false
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_enr public.app_testers;
  v_pkg text;
  v_state text;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  select * into v_enr from public.app_testers e
  where e.app_id = p_app_id and e.tester_id = v_uid and e.status = 'joined';
  if not found then perform public.fn_raise('not_enrolled'); end if;

  select a.package_name into v_pkg from public.apps a where a.id = p_app_id;
  v_state := case when coalesce(p_installed, false) then 'Installed' else 'Not Installed' end;

  update public.app_testers e
     set installed_verified = coalesce(p_installed, e.installed_verified),
         installed_at = case
           when coalesce(p_installed, false) then coalesce(e.installed_at, now())
           else e.installed_at
         end,
         last_opened_at = case
           when coalesce(p_opened, false) then now()
           else e.last_opened_at
         end
   where e.id = v_enr.id
  returning * into v_enr;

  insert into public.tester_status (app_id, tester_id, package_name, install_state, verified_at)
  values (p_app_id, v_uid, coalesce(v_pkg, ''), v_state, case when coalesce(p_installed, false) then now() else null end)
  on conflict (app_id, tester_id) do update
    set package_name = excluded.package_name,
        install_state = excluded.install_state,
        verified_at = coalesce(excluded.verified_at, public.tester_status.verified_at);

  return jsonb_build_object(
    'installed_verified', v_enr.installed_verified,
    'install_state', v_state,
    'installed_at', v_enr.installed_at,
    'last_opened_at', v_enr.last_opened_at
  );
end;
$$;

-- Include tester_status fields inside rpc_get_app_progress
create or replace function public.rpc_get_app_progress(p_app_id uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_app public.apps;
  v_today date := public.fn_today();
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  select * into v_app from public.apps where id = p_app_id;
  if not found then perform public.fn_raise('not_found'); end if;
  if v_app.owner_id <> v_uid then perform public.fn_raise('forbidden'); end if;

  return jsonb_build_object(
    'app_id', v_app.id, 'name', v_app.name, 'status', v_app.status,
    'group_url', v_app.group_url,
    'testers_needed', v_app.testers_needed,
    'required_days', public.fn_config_int('required_days'),
    'qualified_days', v_app.qualified_days,
    'opted_in', (select count(*) from public.app_testers e where e.app_id = p_app_id and e.status in ('joined', 'completed')),
    'installed_count', (
      select count(*) from public.app_testers e
      left join public.tester_status ts on ts.app_id = e.app_id and ts.tester_id = e.tester_id
      where e.app_id = p_app_id and e.status in ('joined', 'completed')
        and (e.installed_verified or ts.install_state = 'Installed')
    ),
    'checked_in_today', (select count(*) from public.check_ins c where c.app_id = p_app_id and c.day = v_today),
    'testers', (
      select coalesce(jsonb_agg(jsonb_build_object(
        'tester_id', e.tester_id, 'display_name', p.display_name, 'avatar_url', p.avatar_url,
        'status', e.status, 'joined_at', e.joined_at, 'missed_streak', e.missed_streak,
        'installed_verified', (e.installed_verified or coalesce(ts.install_state = 'Installed', false)),
        'install_state', coalesce(ts.install_state, case when e.installed_verified then 'Installed' else 'Pending' end),
        'installed_version_name', ts.installed_version_name,
        'installed_version_code', ts.installed_version_code,
        'installed_at', coalesce(ts.verified_at, e.installed_at),
        'last_opened_at', e.last_opened_at,
        'streak', public.fn_current_streak(e.id),
        'days_done', (select count(*) from public.check_ins c where c.enrollment_id = e.id),
        'checked_today', exists (select 1 from public.check_ins c where c.enrollment_id = e.id and c.day = v_today),
        'pattern', (select jsonb_agg(exists (select 1 from public.check_ins c where c.enrollment_id = e.id and c.day = v_today - g) order by g desc)
                    from generate_series(0, 13) g)
      ) order by (e.installed_verified or coalesce(ts.install_state = 'Installed', false)) desc, e.joined_at), '[]'::jsonb)
      from public.app_testers e
      join public.profiles p on p.id = e.tester_id
      left join public.tester_status ts on ts.app_id = e.app_id and ts.tester_id = e.tester_id
      where e.app_id = p_app_id and e.status in ('joined', 'completed')),
    'rejoin_requests', (
      select coalesce(jsonb_agg(jsonb_build_object(
        'tester_id', r.tester_id, 'display_name', p.display_name, 'avatar_url', p.avatar_url,
        'requested_at', r.created_at) order by r.created_at), '[]'::jsonb)
      from public.rejoin_requests r join public.profiles p on p.id = r.tester_id
      where r.app_id = p_app_id and r.status = 'pending')
  );
end;
$$;

-- RLS & Grants
alter table public.tester_status enable row level security;
grant select, insert, update on public.tester_status to authenticated;

drop policy if exists tester_status_select on public.tester_status;
create policy tester_status_select on public.tester_status for select to authenticated
  using (tester_id = (select auth.uid()) or public.fn_owns_app(app_id));

drop policy if exists tester_status_insert on public.tester_status;
create policy tester_status_insert on public.tester_status for insert to authenticated
  with check (tester_id = (select auth.uid()) and public.fn_is_enrolled(app_id));

drop policy if exists tester_status_update on public.tester_status;
create policy tester_status_update on public.tester_status for update to authenticated
  using (tester_id = (select auth.uid()) and public.fn_is_enrolled(app_id))
  with check (tester_id = (select auth.uid()) and public.fn_is_enrolled(app_id));

-- Realtime publication for live owner UI updates
do $$
begin
  if not exists (select 1 from pg_publication_tables
                 where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'tester_status') then
    alter publication supabase_realtime add table public.tester_status;
  end if;
end $$;

revoke execute on function public.rpc_report_install_status(uuid, boolean, boolean) from public, anon;
grant execute on function public.rpc_report_install_status(uuid, boolean, boolean) to authenticated;
grant execute on function public.rpc_get_app_progress(uuid) to authenticated;
