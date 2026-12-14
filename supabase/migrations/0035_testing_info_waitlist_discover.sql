-- 0035_testing_info_waitlist_discover.sql
-- Adds:
--   1) Test instructions (<=500) & login hint (<=200) on apps, rpc_create_app, rpc_update_app, rpc_get_app_detail
--   2) Waitlist table (app_waitlist), rpc_join_waitlist, rpc_leave_waitlist, fn_notify_waitlist, and triggers from drop/leave/remove/deny
--   3) Extended rpc_discover with faces (max 5 public, non-blocked joined testers via LIMITED lateral query) + waitlist/owner flags
-- Safe to run multiple times.

-- ============================================================
-- 1. Test instructions & test login hint columns
-- ============================================================
alter table public.apps
  add column if not exists test_instructions text,
  add column if not exists test_login_hint   text;

alter table public.apps
  drop constraint if exists apps_test_instructions_len;
alter table public.apps
  add constraint apps_test_instructions_len
  check (test_instructions is null or char_length(test_instructions) <= 500);

alter table public.apps
  drop constraint if exists apps_test_login_hint_len;
alter table public.apps
  add constraint apps_test_login_hint_len
  check (test_login_hint is null or char_length(test_login_hint) <= 200);

-- ============================================================
-- 2. Waitlist table & RLS
-- ============================================================
create table if not exists public.app_waitlist (
  app_id     uuid not null references public.apps (id) on delete cascade,
  user_id    uuid not null references public.profiles (id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (app_id, user_id)
);

create index if not exists app_waitlist_app_created_idx
  on public.app_waitlist (app_id, created_at asc);

alter table public.app_waitlist enable row level security;

revoke all on table public.app_waitlist from public, anon, authenticated;
grant select on table public.app_waitlist to authenticated;

drop policy if exists app_waitlist_select on public.app_waitlist;
create policy app_waitlist_select on public.app_waitlist
  for select to authenticated
  using (user_id = (select auth.uid()) or public.fn_owns_app(app_id));

-- ============================================================
-- 3. rpc_create_app (drop old 9-arg signature -> unambiguous 11-arg)
-- ============================================================
drop function if exists public.rpc_create_app(
  text, text, public.app_category, text, text, text, text, int, boolean
);

create or replace function public.rpc_create_app(
  p_name                 text,
  p_package_name         text,
  p_category             public.app_category,
  p_description          text,
  p_icon_url             text,
  p_opt_in_url           text,
  p_group_url            text,
  p_testers_needed       int default 12,
  p_uses_community_group boolean default false,
  p_test_instructions    text default null,
  p_test_login_hint      text default null
)
returns public.apps
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_app public.apps;
  v_constraint text;
  v_active_tests int;
  v_karma int;
  v_use_common boolean := coalesce(p_uses_community_group, false);
  v_common_url text := public.fn_config_text('community_group_url', 'https://groups.google.com/g/app-testers-community');
  v_final_group text;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  select count(*) into v_active_tests from public.app_testers e
  where e.tester_id = v_uid and e.status in ('joined', 'completed');

  select coalesce(p.karma, 0) into v_karma from public.profiles p where p.id = v_uid;

  if v_active_tests < 1 and v_karma < 1 then
    perform public.fn_raise('test_first_required');
  end if;

  v_final_group := case
    when v_use_common then v_common_url
    else btrim(p_group_url)
  end;

  if btrim(v_final_group) = btrim(v_common_url) then
    v_use_common := true;
  end if;

  begin
    insert into public.apps (
      owner_id, name, package_name, category, description, icon_url,
      opt_in_url, group_url, uses_community_group, testers_needed, status, listed_at,
      test_instructions, test_login_hint
    )
    values (
      v_uid, btrim(p_name), btrim(p_package_name), coalesce(p_category, 'tools'),
      nullif(btrim(p_description), ''), nullif(btrim(p_icon_url), ''),
      btrim(p_opt_in_url), v_final_group, v_use_common, coalesce(p_testers_needed, 12),
      'recruiting', now(),
      nullif(btrim(p_test_instructions), ''), nullif(btrim(p_test_login_hint), '')
    )
    returning * into v_app;
  exception
    when check_violation or unique_violation or not_null_violation then
      get stacked diagnostics v_constraint = constraint_name;
      perform public.fn_raise('invalid_input', v_constraint);
  end;

  return v_app;
end;
$$;

-- ============================================================
-- 4. rpc_update_app (allow test_instructions & test_login_hint)
-- ============================================================
create or replace function public.rpc_update_app(p_app_id uuid, p_fields jsonb)
returns public.apps
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_app public.apps;
  v_taken int;
  v_needed int;
  v_status public.app_status;
  v_constraint text;
  v_key text;
  v_use_common boolean;
  v_common_url text := public.fn_config_text('community_group_url', 'https://groups.google.com/g/app-testers-community');
  v_group_url text;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  if p_fields is null or jsonb_typeof(p_fields) <> 'object' then
    perform public.fn_raise('invalid_input', 'fields');
  end if;

  for v_key in select jsonb_object_keys(p_fields) loop
    if v_key not in ('name', 'category', 'description', 'icon_url', 'opt_in_url',
                     'group_url', 'uses_community_group', 'testers_needed', 'status',
                     'test_instructions', 'test_login_hint') then
      perform public.fn_raise('invalid_input', v_key);
    end if;
  end loop;

  select * into v_app from public.apps where id = p_app_id for update;
  if not found then perform public.fn_raise('not_found'); end if;
  if v_app.owner_id <> v_uid then perform public.fn_raise('forbidden'); end if;
  if v_app.status in ('draft', 'completed') then perform public.fn_raise('app_not_open'); end if;

  select count(*) into v_taken from public.app_testers e
  where e.app_id = p_app_id and e.status in ('joined', 'completed');

  v_needed := case when p_fields ? 'testers_needed' then (p_fields ->> 'testers_needed')::int
                   else v_app.testers_needed end;
  if v_needed < v_taken then perform public.fn_raise('invalid_input', 'testers_needed_below_joined'); end if;

  v_status := v_app.status;
  if p_fields ? 'status' then
    case p_fields ->> 'status'
      when 'paused' then v_status := 'paused';
      when 'active' then
        if v_app.status <> 'paused' then perform public.fn_raise('invalid_input', 'status'); end if;
        v_status := 'recruiting';
      else perform public.fn_raise('invalid_input', 'status');
    end case;
  end if;
  if v_status in ('recruiting', 'testing') then
    v_status := case when v_taken >= v_needed then 'testing' else 'recruiting' end;
  end if;

  v_use_common := case
    when p_fields ? 'uses_community_group' then coalesce((p_fields ->> 'uses_community_group')::boolean, false)
    when p_fields ? 'group_url' then (btrim(p_fields ->> 'group_url') = btrim(v_common_url))
    else v_app.uses_community_group
  end;

  v_group_url := case
    when v_use_common then v_common_url
    when p_fields ? 'group_url' then btrim(p_fields ->> 'group_url')
    else v_app.group_url
  end;

  begin
    update public.apps a set
      name                 = case when p_fields ? 'name'              then btrim(p_fields ->> 'name') else a.name end,
      category             = case when p_fields ? 'category'          then (p_fields ->> 'category')::public.app_category else a.category end,
      description          = case when p_fields ? 'description'       then nullif(btrim(p_fields ->> 'description'), '') else a.description end,
      icon_url             = case when p_fields ? 'icon_url'          then nullif(btrim(p_fields ->> 'icon_url'), '') else a.icon_url end,
      opt_in_url           = case when p_fields ? 'opt_in_url'        then btrim(p_fields ->> 'opt_in_url') else a.opt_in_url end,
      group_url            = v_group_url,
      uses_community_group = v_use_common,
      testers_needed       = v_needed,
      status               = v_status,
      test_instructions    = case when p_fields ? 'test_instructions' then nullif(btrim(p_fields ->> 'test_instructions'), '') else a.test_instructions end,
      test_login_hint      = case when p_fields ? 'test_login_hint'   then nullif(btrim(p_fields ->> 'test_login_hint'), '') else a.test_login_hint end
    where a.id = p_app_id
    returning * into v_app;
  exception
    when check_violation or unique_violation or not_null_violation then
      get stacked diagnostics v_constraint = constraint_name;
      perform public.fn_raise('invalid_input', v_constraint);
    when invalid_text_representation then
      perform public.fn_raise('invalid_input', 'bad_value');
  end;

  return v_app;
end;
$$;

-- ============================================================
-- 5. rpc_get_app_detail (login hint ONLY to owner & joined; waitlist fields)
-- ============================================================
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
  v_today date := public.fn_today();
  v_required int := public.fn_config_int('required_days');
  v_can_see_login boolean;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  select * into v_app from public.apps where id = p_app_id;
  if not found or (v_app.status = 'draft' and v_app.owner_id <> v_uid) then perform public.fn_raise('not_found'); end if;
  if v_app.owner_id <> v_uid and public.fn_is_blocked(v_uid, v_app.owner_id) then perform public.fn_raise('blocked'); end if;

  select * into v_enr from public.app_testers e where e.app_id = p_app_id and e.tester_id = v_uid;
  v_can_see_login := (v_app.owner_id = v_uid) or coalesce(v_enr.status = 'joined', false);

  return jsonb_build_object(
    'app', (to_jsonb(v_app) - 'test_login_hint') || jsonb_build_object(
      'test_login_hint', case when v_can_see_login then v_app.test_login_hint else null end,
      'spots_left', public.fn_spots_left(p_app_id),
      'required_days', v_required,
      'opted_in', (select count(*) from public.app_testers e where e.app_id = p_app_id and e.status in ('joined', 'completed'))),
    'is_owner', v_app.owner_id = v_uid,
    'owner', (select jsonb_build_object(
                'id', p.id, 'display_name', p.display_name, 'username', p.username,
                'avatar_url', p.avatar_url, 'karma', p.karma,
                'active_today', exists (select 1 from public.check_ins c where c.tester_id = p.id and c.day = v_today),
                'is_online', public.fn_is_online(p.last_seen_at),
                'last_seen_at', p.last_seen_at
              )
              from public.profiles p where p.id = v_app.owner_id),
    'my_enrollment', case when v_enr.id is null then null else jsonb_build_object(
        'status', v_enr.status, 'joined_at', v_enr.joined_at,
        'installed_verified', v_enr.installed_verified,
        'installed_at', v_enr.installed_at,
        'last_opened_at', v_enr.last_opened_at,
        'streak', public.fn_current_streak(v_enr.id),
        'days_done', (select count(*) from public.check_ins c where c.enrollment_id = v_enr.id),
        'checked_today', exists (select 1 from public.check_ins c where c.enrollment_id = v_enr.id and c.day = v_today)
      ) end,
    'my_rejoin', (select r.status from public.rejoin_requests r where r.app_id = p_app_id and r.tester_id = v_uid),
    'my_waitlisted', exists (select 1 from public.app_waitlist w where w.app_id = p_app_id and w.user_id = v_uid),
    'waitlist_count', (select count(*)::int from public.app_waitlist w where w.app_id = p_app_id),
    'tester_faces', (
      select coalesce(jsonb_agg(jsonb_build_object('id', p.id, 'display_name', p.display_name, 'avatar_url', p.avatar_url)), '[]'::jsonb)
      from (select e.tester_id from public.app_testers e
            where e.app_id = p_app_id and e.status in ('joined', 'completed') order by e.joined_at limit 12) f
      join public.profiles p on p.id = f.tester_id
      where p.is_public and not public.fn_is_blocked(v_uid, p.id))
  );
end;
$$;

-- ============================================================
-- 6. Waitlist RPCs & fn_notify_waitlist
-- ============================================================
create or replace function public.fn_notify_waitlist(p_app_id uuid)
returns int
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_app public.apps;
  v_spots int;
  v_notified int := 0;
  r record;
begin
  select * into v_app from public.apps where id = p_app_id;
  if not found or v_app.status not in ('recruiting', 'testing') then
    return 0;
  end if;

  v_spots := public.fn_spots_left(p_app_id);
  if v_spots <= 0 then
    return 0;
  end if;

  for r in
    delete from public.app_waitlist w
    where (w.app_id, w.user_id) in (
      select w2.app_id, w2.user_id
      from public.app_waitlist w2
      where w2.app_id = p_app_id
      order by w2.created_at asc
      limit 3
      for update skip locked
    )
    returning w.user_id
  loop
    if not public.fn_is_blocked(r.user_id, v_app.owner_id) then
      perform public.fn_notify(
        r.user_id,
        'spot_open',
        'Spot opened in ' || v_app.name,
        'A tester spot just opened in ' || v_app.name || '. Tap to join before it fills up!',
        jsonb_build_object('route', 'app/' || p_app_id, 'app_id', p_app_id)
      );
      v_notified := v_notified + 1;
    end if;
  end loop;

  return v_notified;
end;
$$;

create or replace function public.rpc_join_waitlist(p_app_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_app public.apps;
  v_enr public.app_testers;
  v_taken int;
  v_wl_count int;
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
  if v_taken < v_app.testers_needed then perform public.fn_raise('not_full'); end if;

  if exists (select 1 from public.app_waitlist w where w.app_id = p_app_id and w.user_id = v_uid) then
    perform public.fn_raise('already_waitlisted');
  end if;

  select count(*) into v_wl_count from public.app_waitlist w where w.app_id = p_app_id;
  if v_wl_count >= 50 then perform public.fn_raise('waitlist_full'); end if;

  insert into public.app_waitlist (app_id, user_id) values (p_app_id, v_uid);
  return jsonb_build_object('ok', true, 'waitlist_count', v_wl_count + 1);
end;
$$;

create or replace function public.rpc_leave_waitlist(p_app_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  delete from public.app_waitlist w where w.app_id = p_app_id and w.user_id = v_uid;
  return jsonb_build_object('ok', true);
end;
$$;

-- ============================================================
-- 7. Call fn_notify_waitlist from leave / remove / decide_rejoin(deny) / rollover(auto-drop)
-- ============================================================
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

  perform public.fn_notify_waitlist(p_app_id);

  return jsonb_build_object('ok', true);
end;
$$;

create or replace function public.rpc_remove_tester(p_app_id uuid, p_tester_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_app public.apps;
  v_rows int;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  select * into v_app from public.apps where id = p_app_id for update;
  if not found then perform public.fn_raise('not_found'); end if;
  if v_app.owner_id <> v_uid then perform public.fn_raise('forbidden'); end if;

  update public.app_testers set status = 'removed', left_at = now()
   where app_id = p_app_id and tester_id = p_tester_id and status = 'joined';
  get diagnostics v_rows = row_count;
  if v_rows = 0 then perform public.fn_raise('not_enrolled'); end if;

  if v_app.status = 'testing' then update public.apps set status = 'recruiting' where id = p_app_id; end if;
  perform public.fn_notify(p_tester_id, 'removed', 'Removed from a test',
    'The developer removed you from ' || v_app.name || '.', jsonb_build_object('route', 'app/' || p_app_id));

  perform public.fn_notify_waitlist(p_app_id);

  return jsonb_build_object('ok', true);
end;
$$;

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
    perform public.fn_notify_waitlist(p_app_id);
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

create or replace function public.fn_daily_rollover(p_day date default null)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_day date := coalesce(p_day, public.fn_today() - 1);
  v_tz text := (select c.value from public.app_config c where c.key = 'timezone');
  v_required int := public.fn_config_int('required_days');
  v_max_missed int := public.fn_config_int('auto_drop_after_missed');
  v_last date;
  r record;
  v_opted int;
  v_checked int;
  v_ok boolean;
  v_next_days int;
  v_days_left int;
  v_completed int := 0;
  v_dropped int := 0;
  v_swaps_completed int := 0;
begin
  select nullif(c.value, '')::date into v_last from public.app_config c where c.key = 'last_rollover_day';
  if v_last is not null and v_last >= v_day then
    return jsonb_build_object('skipped', true, 'last_rollover_day', v_last);
  end if;

  for r in select a.id, a.name, a.owner_id, a.testers_needed, a.qualified_days
           from public.apps a where a.status in ('recruiting', 'testing') for update loop
    select count(*) into v_opted from public.app_testers e
     where e.app_id = r.id and e.status in ('joined', 'completed');
    select count(*) into v_checked from public.check_ins c where c.app_id = r.id and c.day = v_day;
    v_ok := v_opted >= r.testers_needed;

    insert into public.app_daily_snapshots (app_id, day, opted_in, checked_in, qualified)
    values (r.id, v_day, v_opted, v_checked, v_ok)
    on conflict (app_id, day) do update
      set opted_in = excluded.opted_in, checked_in = excluded.checked_in, qualified = excluded.qualified;

    if v_ok then
      v_next_days := least(r.qualified_days + 1, v_required);
      update public.apps set qualified_days = v_next_days where id = r.id;

      v_days_left := v_required - v_next_days;
      if v_days_left in (1, 2) then
        if not exists (
          select 1 from public.notifications n
          where n.user_id = r.owner_id
            and n.type = 'session_nearing_complete'
            and n.data ->> 'app_id' = r.id::text
            and (n.data ->> 'days_left')::int = v_days_left
        ) then
          perform public.fn_notify(
            r.owner_id,
            'session_nearing_complete',
            'Almost at ' || v_required || ' days!',
            r.name || ' reached Day ' || v_next_days || '/' || v_required || ' — only ' || v_days_left ||
              case when v_days_left = 1 then ' day left!' else ' days left!' end,
            jsonb_build_object('route', 'app/' || r.id || '/progress', 'app_id', r.id, 'days_left', v_days_left, 'days_done', v_next_days)
          );
        end if;

        insert into public.notifications (user_id, type, title, body, data)
        select e.tester_id,
               'session_nearing_complete',
               case when v_days_left = 1 then 'Final day of 14-day test!' else '14-day session nearing completion' end,
               r.name || ' is on Day ' || v_next_days || '/' || v_required || ' (' || v_days_left ||
                 case when v_days_left = 1 then ' day' else ' days' end || ' left). Keep checking in daily!',
               jsonb_build_object('route', 'app/' || r.id, 'app_id', r.id, 'days_left', v_days_left, 'days_done', v_next_days)
        from public.app_testers e
        where e.app_id = r.id
          and e.status = 'joined'
          and not exists (
            select 1 from public.notifications n
            where n.user_id = e.tester_id
              and n.type = 'session_nearing_complete'
              and n.data ->> 'app_id' = r.id::text
              and (n.data ->> 'days_left')::int = v_days_left
          );
      end if;

      if r.qualified_days + 1 >= v_required then
        update public.apps set status = 'completed', completed_at = now(), qualified_days = v_required where id = r.id;
        update public.app_testers set status = 'completed' where app_id = r.id and status = 'joined';
        update public.profiles p set karma = p.karma + 1
         where p.id in (select e.tester_id from public.app_testers e where e.app_id = r.id and e.status = 'completed');
        perform public.fn_notify(r.owner_id, 'period_complete', 'Test period complete',
          r.name || ' finished the ' || v_required || '-day closed test. You can apply for production.',
          jsonb_build_object('route', 'app/' || r.id || '/progress', 'app_id', r.id));
        insert into public.notifications (user_id, type, title, body, data)
        select e.tester_id, 'period_complete', 'You finished a test',
               'Thanks for testing ' || r.name || '. +1 karma.',
               jsonb_build_object('route', 'app/' || r.id, 'app_id', r.id)
        from public.app_testers e where e.app_id = r.id and e.status = 'completed';
        v_completed := v_completed + 1;
      end if;
    else
      update public.apps set qualified_days = 0 where id = r.id and qualified_days <> 0;
    end if;
  end loop;

  for r in select e.id as enr_id, e.app_id, e.tester_id, e.missed_streak, a.owner_id, a.name
           from public.app_testers e join public.apps a on a.id = e.app_id
           where e.status = 'joined' and a.status in ('recruiting', 'testing')
             and (e.joined_at at time zone v_tz)::date < v_day
             and not exists (select 1 from public.check_ins c where c.enrollment_id = e.id and c.day = v_day) loop
    if r.missed_streak + 1 >= v_max_missed then
      update public.app_testers set status = 'dropped', left_at = now(), missed_streak = r.missed_streak + 1 where id = r.enr_id;
      update public.profiles set karma = greatest(karma - 1, 0) where id = r.tester_id;
      perform public.fn_notify(r.owner_id, 'tester_missed', 'A tester was dropped',
        'A tester missed ' || v_max_missed || ' days in a row on ' || r.name || ' and was dropped. One spot is open.',
        jsonb_build_object('route', 'app/' || r.app_id || '/progress', 'app_id', r.app_id, 'tester_id', r.tester_id));
      perform public.fn_notify(r.tester_id, 'dropped', 'You were dropped from a test',
        'You missed ' || v_max_missed || ' check-ins in a row on ' || r.name || '.',
        jsonb_build_object('route', 'app/' || r.app_id, 'app_id', r.app_id));
      perform public.fn_notify_waitlist(r.app_id);
      v_dropped := v_dropped + 1;
    else
      update public.app_testers set missed_streak = r.missed_streak + 1 where id = r.enr_id;
      -- one more miss would drop them: warn the developer and the tester while there is still time
      if r.missed_streak + 2 = v_max_missed then
        perform public.fn_notify(r.owner_id, 'tester_at_risk', 'A tester is about to be dropped',
          'A tester has missed ' || (r.missed_streak + 1) || ' days in a row on ' || r.name || '. One more missed day and they are dropped. Send a nudge.',
          jsonb_build_object('route', 'app/' || r.app_id || '/progress', 'app_id', r.app_id, 'tester_id', r.tester_id));
        perform public.fn_notify(r.tester_id, 'drop_warning', 'Check in today',
          'You missed ' || (r.missed_streak + 1) || ' days on ' || r.name || '. Miss one more and you will be dropped from the test.',
          jsonb_build_object('route', 'app/' || r.app_id, 'app_id', r.app_id));
      end if;
    end if;
  end loop;

  update public.apps a set status = 'recruiting'
   where a.status = 'testing'
     and (select count(*) from public.app_testers e where e.app_id = a.id and e.status in ('joined', 'completed')) < a.testers_needed;

  v_swaps_completed := public.fn_sync_swap_completions(null);

  insert into public.app_config (key, value) values ('last_rollover_day', v_day::text)
  on conflict (key) do update set value = excluded.value;

  return jsonb_build_object('day', v_day, 'completed', v_completed, 'dropped', v_dropped, 'swaps_completed', v_swaps_completed);
end;
$$;

-- ============================================================
-- 8. rpc_discover (extend newest 0031 version with faces, my_waitlisted, is_owner)
-- ============================================================
create or replace function public.rpc_discover(
  p_q text default null, p_category text default null, p_limit int default 20, p_offset int default 0)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_cat public.app_category;
  v_q text := nullif(btrim(p_q), '');
  v_today date := public.fn_today();
  v_cutoff timestamptz := now() - interval '5 minutes';
  v_required int := public.fn_config_int('required_days');
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  begin
    v_cat := nullif(btrim(p_category), '')::public.app_category;
  exception when invalid_text_representation then
    perform public.fn_raise('invalid_input', 'category');
  end;

  return (
    select coalesce(jsonb_agg(t order by t.has_spots desc, t.owner_is_online desc, t.owner_active_today desc, t.owner_karma desc, t.listed_at desc), '[]'::jsonb)
    from (
      select a.id, a.name, a.icon_url, a.category, a.description, a.testers_needed, a.status,
             a.qualified_days, v_required as required_days, a.listed_at,
             greatest(a.testers_needed - o.opted_in, 0) as spots_left,
             (a.testers_needed > o.opted_in) as has_spots,
             o.opted_in,
             (a.owner_id = v_uid) as is_owner,
             p.display_name as owner_name, p.avatar_url as owner_avatar, p.karma as owner_karma,
             act.active_today as owner_active_today,
             (p.last_seen_at is not null and p.last_seen_at >= v_cutoff) as owner_is_online,
             p.last_seen_at as owner_last_seen_at,
             (select e.status from public.app_testers e
               where e.app_id = a.id and e.tester_id = v_uid) as my_status,
             exists (select 1 from public.app_waitlist w
               where w.app_id = a.id and w.user_id = v_uid) as my_waitlisted,
             tf.faces
      from public.apps a
      join public.profiles p on p.id = a.owner_id
      cross join lateral (
        select count(*)::int as opted_in
        from public.app_testers e
        where e.app_id = a.id and e.status in ('joined', 'completed')
      ) o
      cross join lateral (
        select exists (
          select 1 from public.check_ins c
          where c.tester_id = a.owner_id and c.day = v_today
        ) as active_today
      ) act
      cross join lateral (
        select coalesce(jsonb_agg(jsonb_build_object(
          'id', fp.id,
          'display_name', fp.display_name,
          'avatar_url', fp.avatar_url
        ) order by fp.joined_at asc), '[]'::jsonb) as faces
        from (
          select tp.id, tp.display_name, tp.avatar_url, e.joined_at
          from public.app_testers e
          join public.profiles tp on tp.id = e.tester_id
          where e.app_id = a.id
            and e.status in ('joined', 'completed')
            and tp.is_public
            and not public.fn_is_blocked(v_uid, tp.id)
          order by e.joined_at asc
          limit 5
        ) fp
      ) tf
      where a.status in ('recruiting', 'testing') and a.owner_id <> v_uid
        and not exists (
          select 1 from public.blocks b
          where (b.blocker_id = v_uid and b.blocked_id = a.owner_id)
             or (b.blocker_id = a.owner_id and b.blocked_id = v_uid)
        )
        and (v_cat is null or a.category = v_cat)
        and (v_q is null or a.name ilike '%' || v_q || '%' or a.description ilike '%' || v_q || '%' or p.display_name ilike '%' || v_q || '%')
      order by (a.testers_needed > o.opted_in) desc,
               (p.last_seen_at is not null and p.last_seen_at >= v_cutoff) desc,
               act.active_today desc,
               p.karma desc, a.listed_at desc nulls last
      limit least(greatest(coalesce(p_limit, 20), 1), 50) offset greatest(coalesce(p_offset, 0), 0)
    ) t);
end;
$$;

-- ============================================================
-- 9. Grants & Revokes
-- ============================================================
revoke execute on function public.fn_notify_waitlist(uuid) from public, anon, authenticated;
revoke execute on function public.fn_daily_rollover(date) from public, anon, authenticated;

revoke execute on function public.rpc_create_app(text, text, public.app_category, text, text, text, text, int, boolean, text, text) from public, anon;
grant execute on function public.rpc_create_app(text, text, public.app_category, text, text, text, text, int, boolean, text, text) to authenticated;

revoke execute on function public.rpc_update_app(uuid, jsonb) from public, anon;
grant execute on function public.rpc_update_app(uuid, jsonb) to authenticated;

revoke execute on function public.rpc_get_app_detail(uuid) from public, anon;
grant execute on function public.rpc_get_app_detail(uuid) to authenticated;

revoke execute on function public.rpc_join_waitlist(uuid) from public, anon;
grant execute on function public.rpc_join_waitlist(uuid) to authenticated;

revoke execute on function public.rpc_leave_waitlist(uuid) from public, anon;
grant execute on function public.rpc_leave_waitlist(uuid) to authenticated;

revoke execute on function public.rpc_leave_app(uuid) from public, anon;
grant execute on function public.rpc_leave_app(uuid) to authenticated;

revoke execute on function public.rpc_remove_tester(uuid, uuid) from public, anon;
grant execute on function public.rpc_remove_tester(uuid, uuid) to authenticated;

revoke execute on function public.rpc_decide_rejoin(uuid, uuid, boolean) from public, anon;
grant execute on function public.rpc_decide_rejoin(uuid, uuid, boolean) to authenticated;

revoke execute on function public.rpc_discover(text, text, int, int) from public, anon;
grant execute on function public.rpc_discover(text, text, int, int) to authenticated;
