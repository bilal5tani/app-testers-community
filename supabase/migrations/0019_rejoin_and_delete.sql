-- 0019_rejoin_and_delete.sql
-- 1) A tester who left (or was auto-dropped) can only come back after the developer approves.
-- 2) A developer can delete their own app; its testers are notified and their enrollments go with it.
-- Safe to run twice.

-- ------------------------------------------------------------ rejoin_requests
create table if not exists public.rejoin_requests (
  id          uuid primary key default gen_random_uuid(),
  app_id      uuid not null references public.apps(id) on delete cascade,
  tester_id   uuid not null references public.profiles(id) on delete cascade,
  status      text not null default 'pending' check (status in ('pending', 'approved', 'denied')),
  created_at  timestamptz not null default now(),
  decided_at  timestamptz,
  unique (app_id, tester_id)
);
create index if not exists rejoin_requests_app_idx on public.rejoin_requests (app_id, status);

alter table public.rejoin_requests enable row level security;
drop policy if exists rejoin_requests_select on public.rejoin_requests;
create policy rejoin_requests_select on public.rejoin_requests for select to authenticated
  using (tester_id = (select auth.uid()) or public.fn_owns_app(app_id));

do $$
begin
  if not exists (select 1 from pg_publication_tables
                 where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'rejoin_requests') then
    alter publication supabase_realtime add table public.rejoin_requests;
  end if;
end $$;

-- ------------------------------------------------------------ join: dropped testers need approval
create or replace function public.rpc_join_app(p_app_id uuid)
returns public.app_testers
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_app public.apps;
  v_enr public.app_testers;
  v_taken int;
  v_active int;
  v_name text;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  select * into v_app from public.apps where id = p_app_id for update;
  if not found or v_app.status = 'draft' then perform public.fn_raise('not_found'); end if;
  if v_app.owner_id = v_uid then perform public.fn_raise('own_app'); end if;
  if public.fn_is_blocked(v_uid, v_app.owner_id) then perform public.fn_raise('blocked'); end if;
  if v_app.status not in ('recruiting', 'testing') then perform public.fn_raise('app_not_open'); end if;

  select * into v_enr from public.app_testers e where e.app_id = p_app_id and e.tester_id = v_uid;
  if found then
    if v_enr.status in ('joined', 'completed') then perform public.fn_raise('already_joined'); end if;
    if v_enr.status = 'removed' then perform public.fn_raise('forbidden'); end if;
    if v_enr.status = 'dropped' then perform public.fn_raise('rejoin_needs_approval'); end if;
  end if;

  select count(*) into v_taken from public.app_testers e
  where e.app_id = p_app_id and e.status in ('joined', 'completed');
  if v_taken >= v_app.testers_needed then perform public.fn_raise('app_full'); end if;

  select count(*) into v_active from public.app_testers e
  where e.tester_id = v_uid and e.status = 'joined';
  if v_active >= public.fn_config_int('max_active_tests') then perform public.fn_raise('too_many_active_tests'); end if;

  insert into public.app_testers (app_id, tester_id) values (p_app_id, v_uid) returning * into v_enr;

  if v_taken + 1 >= v_app.testers_needed and v_app.status = 'recruiting' then
    update public.apps set status = 'testing' where id = p_app_id;
  end if;

  select p.display_name into v_name from public.profiles p where p.id = v_uid;
  insert into public.notifications (user_id, type, title, body, data)
  values (v_app.owner_id, 'tester_joined', 'New tester joined',
          coalesce(v_name, 'Someone') || ' joined ' || v_app.name,
          jsonb_build_object('route', 'app/' || p_app_id || '/progress', 'app_id', p_app_id, 'tester_id', v_uid));

  return v_enr;
end;
$$;

-- ------------------------------------------------------------ tester asks to come back
create or replace function public.rpc_request_rejoin(p_app_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_app public.apps;
  v_enr public.app_testers;
  v_req public.rejoin_requests;
  v_name text;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  select * into v_app from public.apps where id = p_app_id;
  if not found or v_app.status = 'draft' then perform public.fn_raise('not_found'); end if;
  if public.fn_is_blocked(v_uid, v_app.owner_id) then perform public.fn_raise('blocked'); end if;
  if v_app.status not in ('recruiting', 'testing') then perform public.fn_raise('app_not_open'); end if;

  select * into v_enr from public.app_testers e where e.app_id = p_app_id and e.tester_id = v_uid;
  if not found or v_enr.status <> 'dropped' then perform public.fn_raise('forbidden'); end if;

  select * into v_req from public.rejoin_requests r where r.app_id = p_app_id and r.tester_id = v_uid;
  if found then
    if v_req.status = 'pending' then return jsonb_build_object('ok', true, 'status', 'pending'); end if;
    -- an earlier approval was already used up (they left again): a new request is allowed
    if v_req.status = 'denied' then perform public.fn_raise('rejoin_denied'); end if;
    update public.rejoin_requests set status = 'pending', created_at = now(), decided_at = null where id = v_req.id;
  else
    insert into public.rejoin_requests (app_id, tester_id) values (p_app_id, v_uid);
  end if;

  select p.display_name into v_name from public.profiles p where p.id = v_uid;
  perform public.fn_notify(v_app.owner_id, 'rejoin_request', 'Rejoin request',
    coalesce(v_name, 'A tester') || ' wants to rejoin ' || v_app.name || '. Approve or decline.',
    jsonb_build_object('route', 'app/' || p_app_id || '/progress', 'app_id', p_app_id, 'tester_id', v_uid));

  return jsonb_build_object('ok', true, 'status', 'pending');
end;
$$;

-- ------------------------------------------------------------ developer decides
create or replace function public.rpc_decide_rejoin(p_app_id uuid, p_tester_id uuid, p_approve boolean)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_app public.apps;
  v_req public.rejoin_requests;
  v_taken int;
  v_active int;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  select * into v_app from public.apps where id = p_app_id for update;
  if not found then perform public.fn_raise('not_found'); end if;
  if v_app.owner_id <> v_uid then perform public.fn_raise('forbidden'); end if;

  select * into v_req from public.rejoin_requests r
  where r.app_id = p_app_id and r.tester_id = p_tester_id and r.status = 'pending';
  if not found then perform public.fn_raise('not_found'); end if;

  if not p_approve then
    update public.rejoin_requests set status = 'denied', decided_at = now() where id = v_req.id;
    perform public.fn_notify(p_tester_id, 'rejoin_denied', 'Rejoin declined',
      'The developer declined your request to rejoin ' || v_app.name || '.',
      jsonb_build_object('route', 'app/' || p_app_id, 'app_id', p_app_id));
    return jsonb_build_object('ok', true, 'status', 'denied');
  end if;

  if v_app.status not in ('recruiting', 'testing') then perform public.fn_raise('app_not_open'); end if;
  select count(*) into v_taken from public.app_testers e
  where e.app_id = p_app_id and e.status in ('joined', 'completed');
  if v_taken >= v_app.testers_needed then perform public.fn_raise('app_full'); end if;
  select count(*) into v_active from public.app_testers e where e.tester_id = p_tester_id and e.status = 'joined';
  if v_active >= public.fn_config_int('max_active_tests') then perform public.fn_raise('too_many_active_tests'); end if;

  update public.app_testers e
     set status = 'joined', joined_at = now(), left_at = null, missed_streak = 0
   where e.app_id = p_app_id and e.tester_id = p_tester_id and e.status = 'dropped';
  if not found then perform public.fn_raise('not_enrolled'); end if;

  update public.rejoin_requests set status = 'approved', decided_at = now() where id = v_req.id;

  if v_taken + 1 >= v_app.testers_needed and v_app.status = 'recruiting' then
    update public.apps set status = 'testing' where id = p_app_id;
  end if;

  perform public.fn_notify(p_tester_id, 'rejoin_approved', 'You are back in',
    'The developer approved your request. Welcome back to ' || v_app.name || '.',
    jsonb_build_object('route', 'app/' || p_app_id, 'app_id', p_app_id));
  return jsonb_build_object('ok', true, 'status', 'approved');
end;
$$;

-- When an approved tester leaves again, the old approval must not be reusable.
create or replace function public.rpc_leave_app(p_app_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_app public.apps;
  v_enr public.app_testers;
  v_name text;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  select * into v_app from public.apps where id = p_app_id for update;
  if not found then perform public.fn_raise('not_found'); end if;

  select * into v_enr from public.app_testers e
  where e.app_id = p_app_id and e.tester_id = v_uid and e.status = 'joined';
  if not found then perform public.fn_raise('not_enrolled'); end if;

  update public.app_testers set status = 'dropped', left_at = now() where id = v_enr.id;
  delete from public.rejoin_requests where app_id = p_app_id and tester_id = v_uid and status = 'approved';

  if v_app.status = 'testing' then
    update public.apps set status = 'recruiting' where id = p_app_id;
  end if;

  select p.display_name into v_name from public.profiles p where p.id = v_uid;
  insert into public.notifications (user_id, type, title, body, data)
  values (v_app.owner_id, 'tester_left', 'A tester left',
          coalesce(v_name, 'Someone') || ' left ' || v_app.name || '. One spot is open again.',
          jsonb_build_object('route', 'app/' || p_app_id || '/progress', 'app_id', p_app_id, 'tester_id', v_uid));

  return jsonb_build_object('ok', true);
end;
$$;

-- ------------------------------------------------------------ delete app
create or replace function public.rpc_delete_app(p_app_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_app public.apps;
  v_t uuid;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  select * into v_app from public.apps where id = p_app_id for update;
  if not found then perform public.fn_raise('not_found'); end if;
  if v_app.owner_id <> v_uid then perform public.fn_raise('forbidden'); end if;

  -- Tell everyone still in the test, then remove the app (enrollments, check-ins, requests cascade).
  for v_t in
    select e.tester_id from public.app_testers e
    where e.app_id = p_app_id and e.status in ('joined', 'completed')
  loop
    perform public.fn_notify(v_t, 'app_deleted', 'App removed',
      'The developer deleted ' || v_app.name || '. You no longer need to test it, and it no longer counts toward your active tests.',
      jsonb_build_object('app_name', v_app.name));
  end loop;

  delete from public.apps where id = p_app_id;
  return jsonb_build_object('ok', true);
end;
$$;

-- ------------------------------------------------------------ detail: my_rejoin
create or replace function public.rpc_get_app_detail(p_app_id uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_app public.apps;
  v_enr public.app_testers;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  select * into v_app from public.apps where id = p_app_id;
  if not found or (v_app.status = 'draft' and v_app.owner_id <> v_uid) then perform public.fn_raise('not_found'); end if;
  if v_app.owner_id <> v_uid and public.fn_is_blocked(v_uid, v_app.owner_id) then perform public.fn_raise('blocked'); end if;

  select * into v_enr from public.app_testers e where e.app_id = p_app_id and e.tester_id = v_uid;

  return jsonb_build_object(
    'app', to_jsonb(v_app) || jsonb_build_object(
      'spots_left', public.fn_spots_left(p_app_id),
      'opted_in', (select count(*) from public.app_testers e where e.app_id = p_app_id and e.status in ('joined', 'completed'))),
    'is_owner', v_app.owner_id = v_uid,
    'owner', (select jsonb_build_object('id', p.id, 'display_name', p.display_name, 'username', p.username,
                                        'avatar_url', p.avatar_url, 'karma', p.karma)
              from public.profiles p where p.id = v_app.owner_id),
    'my_enrollment', case when v_enr.id is null then null else jsonb_build_object(
        'status', v_enr.status, 'joined_at', v_enr.joined_at,
        'streak', public.fn_current_streak(v_enr.id),
        'days_done', (select count(*) from public.check_ins c where c.enrollment_id = v_enr.id),
        'checked_today', exists (select 1 from public.check_ins c where c.enrollment_id = v_enr.id and c.day = public.fn_today())
      ) end,
    -- null, 'pending' or 'denied'
    'my_rejoin', (select r.status from public.rejoin_requests r where r.app_id = p_app_id and r.tester_id = v_uid),
    'tester_faces', (
      select coalesce(jsonb_agg(jsonb_build_object('id', p.id, 'display_name', p.display_name, 'avatar_url', p.avatar_url)), '[]'::jsonb)
      from (select e.tester_id from public.app_testers e
            where e.app_id = p_app_id and e.status in ('joined', 'completed') order by e.joined_at limit 12) f
      join public.profiles p on p.id = f.tester_id
      where p.is_public and not public.fn_is_blocked(v_uid, p.id))
  );
end;
$$;

-- ------------------------------------------------------------ progress: rejoin_requests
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
    'testers_needed', v_app.testers_needed,
    'required_days', public.fn_config_int('required_days'),
    'qualified_days', v_app.qualified_days,
    'opted_in', (select count(*) from public.app_testers e where e.app_id = p_app_id and e.status in ('joined', 'completed')),
    'checked_in_today', (select count(*) from public.check_ins c where c.app_id = p_app_id and c.day = v_today),
    'testers', (
      select coalesce(jsonb_agg(jsonb_build_object(
        'tester_id', e.tester_id, 'display_name', p.display_name, 'avatar_url', p.avatar_url,
        'status', e.status, 'joined_at', e.joined_at, 'missed_streak', e.missed_streak,
        'streak', public.fn_current_streak(e.id),
        'days_done', (select count(*) from public.check_ins c where c.enrollment_id = e.id),
        'checked_today', exists (select 1 from public.check_ins c where c.enrollment_id = e.id and c.day = v_today),
        'pattern', (select jsonb_agg(exists (select 1 from public.check_ins c where c.enrollment_id = e.id and c.day = v_today - g) order by g desc)
                    from generate_series(0, 13) g)
      ) order by e.joined_at), '[]'::jsonb)
      from public.app_testers e join public.profiles p on p.id = e.tester_id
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

-- ------------------------------------------------------------ grants
revoke execute on function public.rpc_request_rejoin(uuid)                 from public, anon;
revoke execute on function public.rpc_decide_rejoin(uuid, uuid, boolean)   from public, anon;
revoke execute on function public.rpc_delete_app(uuid)                     from public, anon;
grant execute on function public.rpc_join_app(uuid)                        to authenticated;
grant execute on function public.rpc_leave_app(uuid)                       to authenticated;
grant execute on function public.rpc_request_rejoin(uuid)                  to authenticated;
grant execute on function public.rpc_decide_rejoin(uuid, uuid, boolean)    to authenticated;
grant execute on function public.rpc_delete_app(uuid)                      to authenticated;
grant execute on function public.rpc_get_app_detail(uuid)                  to authenticated;
grant execute on function public.rpc_get_app_progress(uuid)                to authenticated;
