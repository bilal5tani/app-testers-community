-- 0023_install_and_fair_queue.sql
-- 1) App install verification tracking on enrollments + owner Live Progress visibility
-- 2) Test-first reciprocity gate on rpc_create_app + active-today priority boost on Discover/Home
-- 3) Live session fields (testers_needed, qualified_days, required_days, status) on Discover & Home
-- 4) Add public.apps to supabase_realtime for live slot updates
-- Safe to run multiple times.

-- ------------------------------------------------------------ 1. Install tracking columns
alter table public.app_testers
  add column if not exists installed_verified boolean not null default false,
  add column if not exists installed_at timestamptz,
  add column if not exists last_opened_at timestamptz;

-- ------------------------------------------------------------ 2. Report install / launch verification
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
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  select * into v_enr from public.app_testers e
  where e.app_id = p_app_id and e.tester_id = v_uid and e.status = 'joined';
  if not found then perform public.fn_raise('not_enrolled'); end if;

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

  return jsonb_build_object(
    'installed_verified', v_enr.installed_verified,
    'installed_at', v_enr.installed_at,
    'last_opened_at', v_enr.last_opened_at
  );
end;
$$;

-- ------------------------------------------------------------ 3. Test-first reciprocity gate on listing
create or replace function public.rpc_create_app(
  p_name           text,
  p_package_name   text,
  p_category       public.app_category,
  p_description    text,
  p_icon_url       text,
  p_opt_in_url     text,
  p_group_url      text,
  p_testers_needed int default 12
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
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  select count(*) into v_active_tests from public.app_testers e
  where e.tester_id = v_uid and e.status in ('joined', 'completed');

  select coalesce(p.karma, 0) into v_karma from public.profiles p where p.id = v_uid;

  if v_active_tests < 1 and v_karma < 1 then
    perform public.fn_raise('test_first_required');
  end if;

  begin
    insert into public.apps (owner_id, name, package_name, category, description, icon_url,
                             opt_in_url, group_url, testers_needed, status, listed_at)
    values (v_uid, btrim(p_name), btrim(p_package_name), coalesce(p_category, 'tools'),
            nullif(btrim(p_description), ''), nullif(btrim(p_icon_url), ''),
            btrim(p_opt_in_url), btrim(p_group_url), coalesce(p_testers_needed, 12),
            'recruiting', now())
    returning * into v_app;
  exception
    when check_violation or unique_violation or not_null_violation then
      get stacked diagnostics v_constraint = constraint_name;
      perform public.fn_raise('invalid_input', v_constraint);
  end;

  return v_app;
end;
$$;

-- ------------------------------------------------------------ 4. Home with live eligibility & install status
create or replace function public.rpc_get_home()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_today date := public.fn_today();
  v_required int := public.fn_config_int('required_days');
  v_active_tests int;
  v_karma int;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  select count(*) into v_active_tests from public.app_testers e
  where e.tester_id = v_uid and e.status in ('joined', 'completed');

  select coalesce(p.karma, 0) into v_karma from public.profiles p where p.id = v_uid;

  return jsonb_build_object(
    'active_tests_count', v_active_tests,
    'karma', v_karma,
    'can_list_app', (v_active_tests >= 1 or v_karma >= 1),
    'my_apps', (
      select coalesce(jsonb_agg(jsonb_build_object(
        'id', a.id, 'name', a.name, 'icon_url', a.icon_url, 'status', a.status,
        'testers_needed', a.testers_needed, 'qualified_days', a.qualified_days,
        'opted_in', o.opted_in,
        'checked_in_today', (select count(*) from public.check_ins c where c.app_id = a.id and c.day = v_today)
      ) order by a.created_at desc), '[]'::jsonb)
      from public.apps a
      cross join lateral (select count(*)::int as opted_in from public.app_testers e
                          where e.app_id = a.id and e.status in ('joined', 'completed')) o
      where a.owner_id = v_uid and a.status <> 'draft'),
    'today', (
      select coalesce(jsonb_agg(jsonb_build_object(
        'app_id', a.id, 'name', a.name, 'icon_url', a.icon_url, 'package_name', a.package_name,
        'opt_in_url', a.opt_in_url,
        'checked_today', exists (select 1 from public.check_ins c where c.enrollment_id = e.id and c.day = v_today),
        'installed_verified', e.installed_verified,
        'required_days', v_required,
        'streak', public.fn_current_streak(e.id),
        'days_done', (select count(*) from public.check_ins c where c.enrollment_id = e.id)
      ) order by a.name), '[]'::jsonb)
      from public.app_testers e join public.apps a on a.id = e.app_id
      where e.tester_id = v_uid and e.status = 'joined'),
    'needs_testers', (
      select coalesce(jsonb_agg(t), '[]'::jsonb) from (
        select a.id, a.name, a.icon_url, a.category, a.status,
               a.testers_needed, a.qualified_days, v_required as required_days,
               public.fn_spots_left(a.id) as spots_left,
               (select count(*) from public.app_testers e
                 where e.app_id = a.id and e.status in ('joined', 'completed'))::int as opted_in,
               p.display_name as owner_name, p.karma as owner_karma,
               exists (select 1 from public.check_ins c where c.tester_id = a.owner_id and c.day = v_today) as owner_active_today
        from public.apps a join public.profiles p on p.id = a.owner_id
        where a.status = 'recruiting' and a.owner_id <> v_uid
          and not public.fn_is_blocked(v_uid, a.owner_id)
          and not exists (select 1 from public.app_testers e
                          where e.app_id = a.id and e.tester_id = v_uid and e.status in ('joined', 'completed'))
        order by exists (select 1 from public.check_ins c where c.tester_id = a.owner_id and c.day = v_today) desc,
                 p.karma desc, a.listed_at desc nulls last
        limit 5) t),
    'unread_count', (select count(*) from public.notifications n where n.user_id = v_uid and n.read_at is null)
  );
end;
$$;

-- ------------------------------------------------------------ 5. Discover with live slots, session status, and active-today boost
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
  v_required int := public.fn_config_int('required_days');
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  begin
    v_cat := nullif(btrim(p_category), '')::public.app_category;
  exception when invalid_text_representation then
    perform public.fn_raise('invalid_input', 'category');
  end;

  return (
    select coalesce(jsonb_agg(t order by t.has_spots desc, t.owner_active_today desc, t.owner_karma desc, t.listed_at desc), '[]'::jsonb)
    from (
      select a.id, a.name, a.icon_url, a.category, a.description, a.testers_needed, a.status,
             a.qualified_days, v_required as required_days, a.listed_at,
             public.fn_spots_left(a.id) as spots_left,
             (public.fn_spots_left(a.id) > 0) as has_spots,
             (select count(*) from public.app_testers e
               where e.app_id = a.id and e.status in ('joined', 'completed'))::int as opted_in,
             p.display_name as owner_name, p.avatar_url as owner_avatar, p.karma as owner_karma,
             exists (select 1 from public.check_ins c where c.tester_id = a.owner_id and c.day = v_today) as owner_active_today,
             (select e.status from public.app_testers e
               where e.app_id = a.id and e.tester_id = v_uid) as my_status
      from public.apps a join public.profiles p on p.id = a.owner_id
      where a.status in ('recruiting', 'testing') and a.owner_id <> v_uid
        and not public.fn_is_blocked(v_uid, a.owner_id)
        and (v_cat is null or a.category = v_cat)
        and (v_q is null or a.name ilike '%' || v_q || '%' or a.description ilike '%' || v_q || '%')
      order by (public.fn_spots_left(a.id) > 0) desc,
               exists (select 1 from public.check_ins c where c.tester_id = a.owner_id and c.day = v_today) desc,
               p.karma desc, a.listed_at desc nulls last
      limit least(greatest(coalesce(p_limit, 20), 1), 50) offset greatest(coalesce(p_offset, 0), 0)
    ) t);
end;
$$;

-- ------------------------------------------------------------ 6. App Detail with install verification & required_days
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
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  select * into v_app from public.apps where id = p_app_id;
  if not found or (v_app.status = 'draft' and v_app.owner_id <> v_uid) then perform public.fn_raise('not_found'); end if;
  if v_app.owner_id <> v_uid and public.fn_is_blocked(v_uid, v_app.owner_id) then perform public.fn_raise('blocked'); end if;

  select * into v_enr from public.app_testers e where e.app_id = p_app_id and e.tester_id = v_uid;

  return jsonb_build_object(
    'app', to_jsonb(v_app) || jsonb_build_object(
      'spots_left', public.fn_spots_left(p_app_id),
      'required_days', v_required,
      'opted_in', (select count(*) from public.app_testers e where e.app_id = p_app_id and e.status in ('joined', 'completed'))),
    'is_owner', v_app.owner_id = v_uid,
    'owner', (select jsonb_build_object('id', p.id, 'display_name', p.display_name, 'username', p.username,
                                        'avatar_url', p.avatar_url, 'karma', p.karma,
                                        'active_today', exists (select 1 from public.check_ins c where c.tester_id = p.id and c.day = v_today))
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
    'tester_faces', (
      select coalesce(jsonb_agg(jsonb_build_object('id', p.id, 'display_name', p.display_name, 'avatar_url', p.avatar_url)), '[]'::jsonb)
      from (select e.tester_id from public.app_testers e
            where e.app_id = p_app_id and e.status in ('joined', 'completed') order by e.joined_at limit 12) f
      join public.profiles p on p.id = f.tester_id
      where p.is_public and not public.fn_is_blocked(v_uid, p.id))
  );
end;
$$;

-- ------------------------------------------------------------ 7. Owner Live Progress with install verification + group_url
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
    'installed_count', (select count(*) from public.app_testers e where e.app_id = p_app_id and e.status in ('joined', 'completed') and e.installed_verified),
    'checked_in_today', (select count(*) from public.check_ins c where c.app_id = p_app_id and c.day = v_today),
    'testers', (
      select coalesce(jsonb_agg(jsonb_build_object(
        'tester_id', e.tester_id, 'display_name', p.display_name, 'avatar_url', p.avatar_url,
        'status', e.status, 'joined_at', e.joined_at, 'missed_streak', e.missed_streak,
        'installed_verified', e.installed_verified,
        'installed_at', e.installed_at,
        'last_opened_at', e.last_opened_at,
        'streak', public.fn_current_streak(e.id),
        'days_done', (select count(*) from public.check_ins c where c.enrollment_id = e.id),
        'checked_today', exists (select 1 from public.check_ins c where c.enrollment_id = e.id and c.day = v_today),
        'pattern', (select jsonb_agg(exists (select 1 from public.check_ins c where c.enrollment_id = e.id and c.day = v_today - g) order by g desc)
                    from generate_series(0, 13) g)
      ) order by e.installed_verified desc, e.joined_at), '[]'::jsonb)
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

-- ------------------------------------------------------------ 8. Realtime for apps + permissions
do $$
begin
  if not exists (select 1 from pg_publication_tables
                 where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'apps') then
    alter publication supabase_realtime add table public.apps;
  end if;
end $$;

revoke execute on function public.rpc_report_install_status(uuid, boolean, boolean) from public, anon;
grant execute on function public.rpc_report_install_status(uuid, boolean, boolean) to authenticated;
grant execute on function public.rpc_create_app(text, text, public.app_category, text, text, text, text, int) to authenticated;
grant execute on function public.rpc_get_home() to authenticated;
grant execute on function public.rpc_discover(text, text, int, int) to authenticated;
grant execute on function public.rpc_get_app_detail(uuid) to authenticated;
grant execute on function public.rpc_get_app_progress(uuid) to authenticated;
