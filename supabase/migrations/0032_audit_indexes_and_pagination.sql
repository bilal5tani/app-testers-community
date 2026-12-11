-- 0032_audit_indexes_and_pagination.sql
-- Comprehensive query optimization, missing index additions, and bounded/paginated RPCs:
--   1) Adds targeted composite & partial indexes on notifications, apps, app_testers,
--      profiles, swap_requests, and rejoin_requests
--   2) Eliminates 14*N correlated check_ins queries in rpc_get_app_progress via single-pass aggregation
--   3) Fixes rpc_get_swap_hub 'completed' limit bug (moved inside inner subquery), bounds active/incoming/outgoing,
--      and adds p_limit/p_offset pagination + candidates_has_more on candidates
--   4) Adds p_offset pagination + has_more to rpc_get_leaderboard
--   5) Bounds rpc_get_profile, rpc_list_blocks, rpc_get_tester_emails, and rpc_get_tester_profile
-- Safe to run multiple times.

-- ------------------------------------------------------------ 1. Missing composite & partial indexes
-- Notifications cursor pagination & fast unread count
create index if not exists notifications_user_created_idx
  on public.notifications (user_id, created_at desc);

create index if not exists notifications_user_unread_idx
  on public.notifications (user_id)
  where read_at is null;

-- Open queue listings & owner apps
create index if not exists apps_open_listing_idx
  on public.apps (status, listed_at desc nulls last)
  where status in ('recruiting', 'testing');

create index if not exists apps_owner_created_idx
  on public.apps (owner_id, created_at desc)
  include (status);

-- Partial indexes for active/completed enrollments (skips dropped/removed rows)
create index if not exists app_testers_active_app_idx
  on public.app_testers (app_id, joined_at)
  where status in ('joined', 'completed');

create index if not exists app_testers_active_tester_idx
  on public.app_testers (tester_id, joined_at desc)
  where status in ('joined', 'completed');

-- Public profiles for leaderboard & discover joins
create index if not exists profiles_public_karma_idx
  on public.profiles (karma desc, created_at asc)
  where is_public;

-- Completed swaps & target lookups
create index if not exists swap_requests_completed_req_idx
  on public.swap_requests (requester_id, completed_at desc nulls last)
  where status = 'completed';

create index if not exists swap_requests_completed_tgt_idx
  on public.swap_requests (target_id, completed_at desc nulls last)
  where status = 'completed';

-- Pending rejoin requests
create index if not exists rejoin_requests_pending_app_idx
  on public.rejoin_requests (app_id, created_at)
  where status = 'pending';

-- ------------------------------------------------------------ 2. Single-pass rpc_get_app_progress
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

  return (
    with enr as (
      select
        e.id as enrollment_id,
        e.tester_id,
        p.display_name,
        p.avatar_url,
        e.status,
        e.joined_at,
        e.missed_streak,
        e.installed_verified as enr_installed_verified,
        e.installed_at as enr_installed_at,
        e.last_opened_at,
        ts.install_state,
        ts.installed_version_name,
        ts.installed_version_code,
        ts.verified_at,
        (e.installed_verified or coalesce(ts.install_state = 'Installed', false)) as is_installed
      from public.app_testers e
      join public.profiles p on p.id = e.tester_id
      left join public.tester_status ts on ts.app_id = e.app_id and ts.tester_id = e.tester_id
      where e.app_id = p_app_id
        and e.status in ('joined', 'completed')
      order by (e.installed_verified or coalesce(ts.install_state = 'Installed', false)) desc, e.joined_at
      limit 200
    ),
    ci as (
      select
        c.enrollment_id,
        count(*)::int as days_done,
        bool_or(c.day = v_today) as checked_today,
        array_agg(distinct c.day) filter (where c.day >= v_today - 13) as recent_days
      from public.check_ins c
      where c.app_id = p_app_id
      group by c.enrollment_id
    )
    select jsonb_build_object(
      'app_id', v_app.id,
      'name', v_app.name,
      'status', v_app.status,
      'group_url', v_app.group_url,
      'testers_needed', v_app.testers_needed,
      'required_days', public.fn_config_int('required_days'),
      'qualified_days', v_app.qualified_days,
      'opted_in', (select count(*)::int from enr),
      'installed_count', (select count(*)::int from enr where is_installed),
      'checked_in_today', (
        select count(*)::int from ci join enr on enr.enrollment_id = ci.enrollment_id where ci.checked_today
      ),
      'testers', (
        select coalesce(jsonb_agg(jsonb_build_object(
          'tester_id', enr.tester_id,
          'display_name', enr.display_name,
          'avatar_url', enr.avatar_url,
          'status', enr.status,
          'joined_at', enr.joined_at,
          'missed_streak', enr.missed_streak,
          'installed_verified', enr.is_installed,
          'install_state', coalesce(enr.install_state, case when enr.enr_installed_verified then 'Installed' else 'Pending' end),
          'installed_version_name', enr.installed_version_name,
          'installed_version_code', enr.installed_version_code,
          'installed_at', coalesce(enr.verified_at, enr.enr_installed_at),
          'last_opened_at', enr.last_opened_at,
          'streak', case when coalesce(ci.days_done, 0) > 0 then public.fn_current_streak(enr.enrollment_id) else 0 end,
          'days_done', coalesce(ci.days_done, 0),
          'checked_today', coalesce(ci.checked_today, false),
          'pattern', (
            select jsonb_agg((v_today - g) = any (coalesce(ci.recent_days, '{}'::date[])) order by g desc)
            from generate_series(0, 13) g
          )
        ) order by enr.is_installed desc, enr.joined_at), '[]'::jsonb)
        from enr
        left join ci on ci.enrollment_id = enr.enrollment_id
      ),
      'rejoin_requests', (
        select coalesce(jsonb_agg(jsonb_build_object(
          'tester_id', r.tester_id,
          'display_name', r.display_name,
          'avatar_url', r.avatar_url,
          'requested_at', r.requested_at
        ) order by r.requested_at), '[]'::jsonb)
        from (
          select r.tester_id, p.display_name, p.avatar_url, r.created_at as requested_at
          from public.rejoin_requests r
          join public.profiles p on p.id = r.tester_id
          where r.app_id = p_app_id and r.status = 'pending'
          order by r.created_at
          limit 50
        ) r
      )
    )
  );
end;
$$;

-- ------------------------------------------------------------ 3. Paginated rpc_get_swap_hub + completed inner limit fix
drop function if exists public.rpc_get_swap_hub(text);

create or replace function public.rpc_get_swap_hub(
  p_q text default null,
  p_limit int default 20,
  p_offset int default 0
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_today date := public.fn_today();
  v_cutoff timestamptz := now() - interval '5 minutes';
  v_required int := public.fn_config_int('required_days');
  v_q text := nullif(btrim(p_q), '');
  v_lim int := least(greatest(coalesce(p_limit, 20), 1), 50);
  v_off int := greatest(coalesce(p_offset, 0), 0);
  v_karma int := 0;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  perform public.fn_touch_presence(v_uid);
  perform public.fn_sync_swap_completions(v_uid);

  select coalesce(p.karma, 0) into v_karma from public.profiles p where p.id = v_uid;

  return (
    with
    my_app_testers as (
      select distinct te.tester_id
      from public.app_testers te
      join public.apps ma on ma.id = te.app_id
      where ma.owner_id = v_uid
        and te.status in ('joined', 'completed')
    ),
    cand_page as (
      select
        a.id as app_id,
        a.name as app_name,
        a.icon_url,
        a.category,
        a.status,
        a.testers_needed,
        greatest(a.testers_needed - o.joined_count, 0) as spots_left,
        o.joined_count,
        p.id as owner_id,
        p.display_name as owner_name,
        p.username as owner_username,
        p.avatar_url as owner_avatar,
        p.karma as owner_karma,
        (p.last_seen_at is not null and p.last_seen_at >= v_cutoff) as is_online,
        p.last_seen_at,
        act.active_today,
        (mt.tester_id is not null) as owner_testing_mine,
        row_number() over (
          order by
            (p.last_seen_at is not null and p.last_seen_at >= v_cutoff) desc,
            act.active_today desc,
            p.last_seen_at desc nulls last,
            p.karma desc,
            (a.testers_needed - o.joined_count) desc,
            a.listed_at desc nulls last,
            a.id
        ) as _rn
      from public.apps a
      join public.profiles p on p.id = a.owner_id
      left join my_app_testers mt on mt.tester_id = p.id
      cross join lateral (
        select count(*)::int as joined_count
        from public.app_testers e
        where e.app_id = a.id and e.status in ('joined', 'completed')
      ) o
      cross join lateral (
        select exists (
          select 1 from public.check_ins ci
          where ci.tester_id = p.id and ci.day = v_today
        ) as active_today
      ) act
      where a.status in ('recruiting', 'testing')
        and a.owner_id <> v_uid
        and (a.testers_needed - o.joined_count) > 0
        and not exists (
          select 1 from public.blocks b
          where (b.blocker_id = v_uid and b.blocked_id = p.id)
             or (b.blocker_id = p.id and b.blocked_id = v_uid)
        )
        and (v_q is null or a.name ilike '%' || v_q || '%' or p.display_name ilike '%' || v_q || '%' or coalesce(p.username::text, '') ilike '%' || v_q || '%')
        and not exists (
          select 1 from public.swap_requests s
          where s.status in ('pending', 'active')
            and ((s.requester_id = v_uid and s.target_app_id = a.id)
              or (s.target_id = v_uid and s.requester_app_id = a.id))
        )
      order by _rn
      limit (v_lim + 1) offset v_off
    ),
    cand_trimmed as (
      select * from cand_page order by _rn limit v_lim
    )
    select jsonb_build_object(
      'my_karma', v_karma,
      'required_days', v_required,
      'completed_swaps_count', (
        select count(*)::int from public.swap_requests s
        where s.status = 'completed' and (s.requester_id = v_uid or s.target_id = v_uid)
      ),
      'candidates_has_more', ((select count(*) from cand_page) > v_lim),
      'my_apps', (
        select coalesce(jsonb_agg(jsonb_build_object(
          'id', a.id,
          'name', a.name,
          'icon_url', a.icon_url,
          'status', a.status,
          'testers_needed', a.testers_needed,
          'spots_left', greatest(a.testers_needed - o.joined_count, 0),
          'joined_count', o.joined_count
        ) order by a.created_at desc), '[]'::jsonb)
        from (
          select id, name, icon_url, status, testers_needed, created_at
          from public.apps
          where owner_id = v_uid and status in ('recruiting', 'testing')
          order by created_at desc
          limit 50
        ) a
        cross join lateral (
          select count(*)::int as joined_count
          from public.app_testers e
          where e.app_id = a.id and e.status in ('joined', 'completed')
        ) o
      ),
      'candidates', (
        select coalesce(jsonb_agg(to_jsonb(c) - '_rn' order by c._rn), '[]'::jsonb)
        from cand_trimmed c
      ),
      'incoming', (
        select coalesce(jsonb_agg(to_jsonb(r) order by r.partner_is_online desc, r.created_at desc), '[]'::jsonb)
        from (
          select
            s.id,
            s.status,
            s.note,
            s.karma_reward,
            s.created_at,
            p.id as partner_id,
            p.display_name as partner_name,
            p.username as partner_username,
            p.avatar_url as partner_avatar,
            p.karma as partner_karma,
            (p.last_seen_at is not null and p.last_seen_at >= v_cutoff) as partner_is_online,
            p.last_seen_at as partner_last_seen_at,
            ta.id as my_app_id,
            ta.name as my_app_name,
            ta.icon_url as my_app_icon,
            ra.id as partner_app_id,
            ra.name as partner_app_name,
            ra.icon_url as partner_app_icon,
            ra.package_name as partner_app_pkg
          from public.swap_requests s
          join public.profiles p on p.id = s.requester_id
          join public.apps ra on ra.id = s.requester_app_id
          join public.apps ta on ta.id = s.target_app_id
          where s.target_id = v_uid and s.status = 'pending'
          order by (p.last_seen_at is not null and p.last_seen_at >= v_cutoff) desc, s.created_at desc
          limit 50
        ) r
      ),
      'outgoing', (
        select coalesce(jsonb_agg(to_jsonb(r) order by r.partner_is_online desc, r.created_at desc), '[]'::jsonb)
        from (
          select
            s.id,
            s.status,
            s.note,
            s.karma_reward,
            s.created_at,
            p.id as partner_id,
            p.display_name as partner_name,
            p.username as partner_username,
            p.avatar_url as partner_avatar,
            p.karma as partner_karma,
            (p.last_seen_at is not null and p.last_seen_at >= v_cutoff) as partner_is_online,
            p.last_seen_at as partner_last_seen_at,
            ra.id as my_app_id,
            ra.name as my_app_name,
            ra.icon_url as my_app_icon,
            ta.id as partner_app_id,
            ta.name as partner_app_name,
            ta.icon_url as partner_app_icon,
            ta.package_name as partner_app_pkg
          from public.swap_requests s
          join public.profiles p on p.id = s.target_id
          join public.apps ra on ra.id = s.requester_app_id
          join public.apps ta on ta.id = s.target_app_id
          where s.requester_id = v_uid and s.status = 'pending'
          order by (p.last_seen_at is not null and p.last_seen_at >= v_cutoff) desc, s.created_at desc
          limit 50
        ) r
      ),
      'active', (
        select coalesce(jsonb_agg(to_jsonb(r) order by r.partner_is_online desc, r.accepted_at desc nulls last), '[]'::jsonb)
        from (
          select
            s.id,
            s.status,
            s.karma_reward,
            s.karma_awarded,
            s.accepted_at,
            v_required as required_days,
            partner_p.id as partner_id,
            partner_p.display_name as partner_name,
            partner_p.username as partner_username,
            partner_p.avatar_url as partner_avatar,
            partner_p.karma as partner_karma,
            (partner_p.last_seen_at is not null and partner_p.last_seen_at >= v_cutoff) as partner_is_online,
            partner_p.last_seen_at as partner_last_seen_at,
            my_app.id as my_app_id,
            my_app.name as my_app_name,
            my_app.icon_url as my_app_icon,
            partner_app.id as partner_app_id,
            partner_app.name as partner_app_name,
            partner_app.icon_url as partner_app_icon,
            partner_app.package_name as partner_app_pkg,
            coalesce((
              select count(*)::int from public.check_ins c
              join public.app_testers e on e.id = c.enrollment_id
              where e.app_id = partner_app.id and e.tester_id = v_uid
            ), 0) as my_days_done,
            coalesce((
              select e.installed_verified from public.app_testers e
              where e.app_id = partner_app.id and e.tester_id = v_uid
            ), false) as my_installed,
            exists (
              select 1 from public.check_ins c
              join public.app_testers e on e.id = c.enrollment_id
              where e.app_id = partner_app.id and e.tester_id = v_uid and c.day = v_today
            ) as my_checked_today,
            coalesce((
              select count(*)::int from public.check_ins c
              join public.app_testers e on e.id = c.enrollment_id
              where e.app_id = my_app.id and e.tester_id = partner_p.id
            ), 0) as partner_days_done,
            coalesce((
              select e.installed_verified from public.app_testers e
              where e.app_id = my_app.id and e.tester_id = partner_p.id
            ), false) as partner_installed,
            exists (
              select 1 from public.check_ins c
              join public.app_testers e on e.id = c.enrollment_id
              where e.app_id = my_app.id and e.tester_id = partner_p.id and c.day = v_today
            ) as partner_checked_today
          from public.swap_requests s
          join public.profiles partner_p on partner_p.id = case when s.requester_id = v_uid then s.target_id else s.requester_id end
          join public.apps my_app on my_app.id = case when s.requester_id = v_uid then s.requester_app_id else s.target_app_id end
          join public.apps partner_app on partner_app.id = case when s.requester_id = v_uid then s.target_app_id else s.requester_app_id end
          where s.status = 'active' and (s.requester_id = v_uid or s.target_id = v_uid)
          order by (partner_p.last_seen_at is not null and partner_p.last_seen_at >= v_cutoff) desc, s.accepted_at desc nulls last
          limit 50
        ) r
      ),
      'completed', (
        select coalesce(jsonb_agg(to_jsonb(r) order by r.completed_at desc nulls last), '[]'::jsonb)
        from (
          select
            s.id,
            s.status,
            s.karma_reward,
            s.karma_awarded,
            s.completed_at,
            partner_p.id as partner_id,
            partner_p.display_name as partner_name,
            partner_p.username as partner_username,
            partner_p.avatar_url as partner_avatar,
            partner_p.karma as partner_karma,
            (partner_p.last_seen_at is not null and partner_p.last_seen_at >= v_cutoff) as partner_is_online,
            partner_p.last_seen_at as partner_last_seen_at,
            my_app.id as my_app_id,
            my_app.name as my_app_name,
            my_app.icon_url as my_app_icon,
            partner_app.id as partner_app_id,
            partner_app.name as partner_app_name,
            partner_app.icon_url as partner_app_icon,
            partner_app.package_name as partner_app_pkg
          from public.swap_requests s
          join public.profiles partner_p on partner_p.id = case when s.requester_id = v_uid then s.target_id else s.requester_id end
          join public.apps my_app on my_app.id = case when s.requester_id = v_uid then s.requester_app_id else s.target_app_id end
          join public.apps partner_app on partner_app.id = case when s.requester_id = v_uid then s.target_app_id else s.requester_app_id end
          where s.status = 'completed' and (s.requester_id = v_uid or s.target_id = v_uid)
          order by s.completed_at desc nulls last
          limit 25
        ) r
      )
    )
  );
end;
$$;

-- ------------------------------------------------------------ 4. Paginated rpc_get_leaderboard
drop function if exists public.rpc_get_leaderboard(text, int);

create or replace function public.rpc_get_leaderboard(
  p_filter text default 'all',
  p_limit int default 25,
  p_offset int default 0
)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_filter text := case
    when lower(coalesce(btrim(p_filter), '')) in ('streaks', 'streak') then 'streaks'
    when lower(coalesce(btrim(p_filter), '')) in ('test_backs', 'reciprocity') then 'test_backs'
    else 'all'
  end;
  v_lim int := least(greatest(coalesce(p_limit, 25), 1), 50);
  v_off int := greatest(coalesce(p_offset, 0), 0);
  v_today date := public.fn_today();
  v_cutoff timestamptz := now() - interval '5 minutes';
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  return (
    with
    visible_profiles as (
      select
        p.id,
        p.display_name,
        p.username,
        p.avatar_url,
        p.karma,
        p.last_seen_at,
        p.created_at
      from public.profiles p
      where (p.is_public or p.id = v_uid)
        and (p.id = v_uid or not exists (
          select 1 from public.blocks b
          where (b.blocker_id = v_uid and b.blocked_id = p.id)
             or (b.blocker_id = p.id and b.blocked_id = v_uid)
        ))
    ),
    enr_agg as (
      select
        e.tester_id,
        count(*) filter (where e.status = 'completed')::int as apps_completed,
        count(*) filter (where e.status = 'joined')::int as active_tests
      from public.app_testers e
      join visible_profiles vp on vp.id = e.tester_id
      where e.status in ('joined', 'completed')
      group by e.tester_id
    ),
    ci_agg as (
      select
        c.tester_id,
        count(*)::int as total_check_ins,
        bool_or(c.day = v_today) as active_today
      from public.check_ins c
      join visible_profiles vp on vp.id = c.tester_id
      group by c.tester_id
    ),
    tb_agg as (
      select
        my_e.tester_id as user_id,
        count(distinct peer_apps.owner_id)::int as test_backs
      from public.app_testers my_e
      join visible_profiles vp on vp.id = my_e.tester_id
      join public.apps peer_apps on peer_apps.id = my_e.app_id
      where my_e.status in ('joined', 'completed')
        and exists (
          select 1
          from public.app_testers their_e
          join public.apps my_apps on my_apps.id = their_e.app_id
          where my_apps.owner_id = my_e.tester_id
            and their_e.tester_id = peer_apps.owner_id
            and their_e.status in ('joined', 'completed')
        )
      group by my_e.tester_id
    ),
    stats as (
      select
        p.id as user_id,
        p.display_name,
        p.username,
        p.avatar_url,
        p.karma,
        p.last_seen_at,
        (p.last_seen_at is not null and p.last_seen_at >= v_cutoff) as is_online,
        p.created_at,
        case when coalesce(ci.total_check_ins, 0) > 0 then public.fn_user_streak(p.id) else 0 end as streak,
        case when coalesce(ci.total_check_ins, 0) > 0 then coalesce((
          select max(public.fn_current_streak(e.id))
          from public.app_testers e
          where e.tester_id = p.id and e.status in ('joined', 'completed')
        ), 0)::int else 0 end as best_app_streak,
        coalesce(ea.apps_completed, 0) as apps_completed,
        coalesce(ea.active_tests, 0) as active_tests,
        coalesce(ci.total_check_ins, 0) as total_check_ins,
        coalesce(ci.active_today, false) as active_today,
        coalesce(tb.test_backs, 0) as test_backs
      from visible_profiles p
      left join enr_agg ea on ea.tester_id = p.id
      left join ci_agg ci on ci.tester_id = p.id
      left join tb_agg tb on tb.user_id = p.id
    ),
    scored as (
      select
        s.*,
        (s.karma * 25 + s.streak * 15 + s.apps_completed * 100 + s.test_backs * 40 + s.total_check_ins * 5)::int as xp,
        case
          when (s.karma * 25 + s.streak * 15 + s.apps_completed * 100 + s.test_backs * 40 + s.total_check_ins * 5) >= 1500
               or s.streak >= 14 then 'Legend'
          when (s.karma * 25 + s.streak * 15 + s.apps_completed * 100 + s.test_backs * 40 + s.total_check_ins * 5) >= 700
               or s.streak >= 7 then 'Champion'
          when (s.karma * 25 + s.streak * 15 + s.apps_completed * 100 + s.test_backs * 40 + s.total_check_ins * 5) >= 250
               or s.test_backs >= 1 then 'Supporter'
          else 'Starter'
        end as tier
      from stats s
    ),
    ranked as (
      select
        sc.*,
        row_number() over (
          order by
            case
              when v_filter = 'streaks' then sc.streak
              when v_filter = 'test_backs' then sc.test_backs
              else sc.xp
            end desc,
            sc.xp desc,
            sc.streak desc,
            sc.total_check_ins desc,
            sc.created_at asc,
            sc.user_id asc
        )::int as rank,
        lag(sc.xp) over (
          order by
            case
              when v_filter = 'streaks' then sc.streak
              when v_filter = 'test_backs' then sc.test_backs
              else sc.xp
            end desc,
            sc.xp desc,
            sc.streak desc,
            sc.total_check_ins desc,
            sc.created_at asc,
            sc.user_id asc
        ) as prev_xp
      from scored sc
    ),
    total_cnt as (
      select count(*)::int as cnt from ranked
    )
    select jsonb_build_object(
      'filter', v_filter,
      'total_testers', (select cnt from total_cnt),
      'has_more', ((select cnt from total_cnt) > (v_off + v_lim)),
      'me', (
        select jsonb_build_object(
          'user_id', r.user_id,
          'display_name', r.display_name,
          'username', r.username,
          'avatar_url', r.avatar_url,
          'rank', r.rank,
          'xp', r.xp,
          'streak', r.streak,
          'best_app_streak', r.best_app_streak,
          'karma', r.karma,
          'apps_completed', r.apps_completed,
          'active_tests', r.active_tests,
          'total_check_ins', r.total_check_ins,
          'test_backs', r.test_backs,
          'active_today', r.active_today,
          'is_online', r.is_online,
          'last_seen_at', r.last_seen_at,
          'tier', r.tier,
          'is_me', true,
          'points_to_next_rank', case when r.rank <= 1 or r.prev_xp is null then 0 else greatest(r.prev_xp - r.xp + 1, 1) end
        )
        from ranked r
        where r.user_id = v_uid
      ),
      'entries', (
        select coalesce(jsonb_agg(jsonb_build_object(
          'user_id', r.user_id,
          'display_name', r.display_name,
          'username', r.username,
          'avatar_url', r.avatar_url,
          'rank', r.rank,
          'xp', r.xp,
          'streak', r.streak,
          'best_app_streak', r.best_app_streak,
          'karma', r.karma,
          'apps_completed', r.apps_completed,
          'active_tests', r.active_tests,
          'total_check_ins', r.total_check_ins,
          'test_backs', r.test_backs,
          'active_today', r.active_today,
          'is_online', r.is_online,
          'last_seen_at', r.last_seen_at,
          'tier', r.tier,
          'is_me', (r.user_id = v_uid)
        ) order by r.rank), '[]'::jsonb)
        from (select * from ranked order by rank limit v_lim offset v_off) r
      ),
      'test_back_recommendations', (
        select coalesce(jsonb_agg(tb), '[]'::jsonb)
        from (
          select distinct on (a.id)
            a.id as app_id,
            a.name as app_name,
            a.icon_url,
            a.category,
            a.testers_needed,
            greatest(a.testers_needed - o.joined_count, 0) as spots_left,
            o.joined_count,
            o2.id as owner_id,
            o2.display_name as owner_name,
            o2.avatar_url as owner_avatar
          from public.app_testers their_e
          join public.apps my_app on my_app.id = their_e.app_id and my_app.owner_id = v_uid
          join public.apps a on a.owner_id = their_e.tester_id and a.status = 'recruiting'
          join public.profiles o2 on o2.id = a.owner_id
          cross join lateral (
            select count(*)::int as joined_count
            from public.app_testers e2
            where e2.app_id = a.id and e2.status in ('joined', 'completed')
          ) o
          where their_e.status in ('joined', 'completed')
            and their_e.tester_id <> v_uid
            and not exists (
              select 1 from public.blocks b
              where (b.blocker_id = v_uid and b.blocked_id = o2.id)
                 or (b.blocker_id = o2.id and b.blocked_id = v_uid)
            )
            and not exists (
              select 1 from public.app_testers mine
              where mine.app_id = a.id and mine.tester_id = v_uid and mine.status in ('joined', 'completed')
            )
          order by a.id, greatest(a.testers_needed - o.joined_count, 0) desc, a.listed_at desc nulls last
          limit 5
        ) tb
      )
    )
  );
end;
$$;

-- ------------------------------------------------------------ 5. Bounded profile, tester profile, blocks & emails
create or replace function public.rpc_get_profile(p_user_id uuid default null)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_id uuid := coalesce(p_user_id, (select auth.uid()));
  v_self boolean;
  v_p public.profiles;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  v_self := v_id = v_uid;
  select * into v_p from public.profiles where id = v_id;
  if not found then perform public.fn_raise('not_found'); end if;
  if not v_self and (not v_p.is_public or public.fn_is_blocked(v_uid, v_id)) then perform public.fn_raise('forbidden'); end if;

  return jsonb_build_object(
    'profile', jsonb_build_object('id', v_p.id, 'username', v_p.username, 'display_name', v_p.display_name,
        'bio', v_p.bio, 'avatar_url', v_p.avatar_url, 'karma', v_p.karma, 'created_at', v_p.created_at)
      || case when v_self then jsonb_build_object('is_public', v_p.is_public, 'show_history', v_p.show_history,
                'find_by_email', v_p.find_by_email, 'theme', v_p.theme, 'language', v_p.language) else '{}'::jsonb end,
    'private', case when v_self then
        (select jsonb_build_object('play_email', pp.play_email, 'device_model', pp.device_model,
                                   'android_version', pp.android_version)
         from public.profile_private pp where pp.user_id = v_id) end,
    'stats', jsonb_build_object(
        'apps_tested', (select count(*) from public.app_testers e where e.tester_id = v_id and e.status = 'completed'),
        'best_streak', (select coalesce(max(public.fn_current_streak(e.id)), 0) from public.app_testers e
                        where e.tester_id = v_id and e.status = 'joined'),
        'testers_received', (select count(*) from public.app_testers e join public.apps a on a.id = e.app_id
                             where a.owner_id = v_id and e.status in ('joined', 'completed')),
        'karma', v_p.karma),
    'my_apps', (
      select coalesce(jsonb_agg(jsonb_build_object(
        'id', a.id, 'name', a.name, 'icon_url', a.icon_url,
        'status', a.status, 'qualified_days', a.qualified_days, 'testers_needed', a.testers_needed
      ) order by a.created_at desc), '[]'::jsonb)
      from (
        select a.id, a.name, a.icon_url, a.status, a.qualified_days, a.testers_needed, a.created_at
        from public.apps a
        where a.owner_id = v_id and (v_self or a.status <> 'draft')
        order by a.created_at desc
        limit 50
      ) a
    ),
    'history', case when v_self or v_p.show_history then (
      select coalesce(jsonb_agg(jsonb_build_object(
        'app_id', h.app_id, 'name', h.name, 'icon_url', h.icon_url,
        'status', h.status, 'joined_at', h.joined_at, 'days_done', h.days_done
      ) order by h.joined_at desc), '[]'::jsonb)
      from (
        select a.id as app_id, a.name, a.icon_url, e.status, e.joined_at,
               (select count(*)::int from public.check_ins c where c.enrollment_id = e.id) as days_done
        from public.app_testers e
        join public.apps a on a.id = e.app_id
        where e.tester_id = v_id
        order by e.joined_at desc
        limit 50
      ) h
    ) else '[]'::jsonb end
  );
end;
$$;

create or replace function public.rpc_get_tester_profile(p_user_id uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_p public.profiles;
  v_cutoff timestamptz := now() - interval '5 minutes';
  v_is_my_tester boolean;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  select * into v_p from public.profiles where id = p_user_id;
  if not found then perform public.fn_raise('not_found'); end if;
  if p_user_id <> v_uid and public.fn_is_blocked(v_uid, p_user_id) then perform public.fn_raise('forbidden'); end if;

  v_is_my_tester := exists (
    select 1 from public.app_testers e join public.apps a on a.id = e.app_id
    where e.tester_id = p_user_id and a.owner_id = v_uid)
   or exists (
    select 1 from public.rejoin_requests r join public.apps a on a.id = r.app_id
    where r.tester_id = p_user_id and a.owner_id = v_uid);

  if p_user_id <> v_uid and not v_p.is_public and not v_is_my_tester then
    perform public.fn_raise('forbidden');
  end if;

  return jsonb_build_object(
    'profile', jsonb_build_object(
      'id', v_p.id,
      'username', v_p.username,
      'display_name', v_p.display_name,
      'bio', v_p.bio,
      'avatar_url', v_p.avatar_url,
      'karma', v_p.karma,
      'is_online', (v_p.last_seen_at is not null and v_p.last_seen_at >= v_cutoff),
      'last_seen_at', v_p.last_seen_at,
      'created_at', v_p.created_at
    ),
    'stats', jsonb_build_object(
      'apps_tested', (select count(*) from public.app_testers e where e.tester_id = p_user_id and e.status = 'completed'),
      'best_streak', (select coalesce(max(public.fn_current_streak(e.id)), 0) from public.app_testers e
                      where e.tester_id = p_user_id and e.status = 'joined'),
      'karma', v_p.karma
    ),
    'with_you', (
      select coalesce(jsonb_agg(jsonb_build_object(
        'app_id', w.app_id, 'name', w.name, 'icon_url', w.icon_url, 'status', w.status,
        'joined_at', w.joined_at, 'days_done', w.days_done
      ) order by w.joined_at desc), '[]'::jsonb)
      from (
        select a.id as app_id, a.name, a.icon_url, e.status, e.joined_at,
               (select count(*)::int from public.check_ins c where c.enrollment_id = e.id) as days_done
        from public.app_testers e
        join public.apps a on a.id = e.app_id
        where e.tester_id = p_user_id and a.owner_id = v_uid
        order by e.joined_at desc
        limit 50
      ) w
    )
  );
end;
$$;

drop function if exists public.rpc_list_blocks();

create or replace function public.rpc_list_blocks(p_limit int default 50, p_offset int default 0)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_lim int := least(greatest(coalesce(p_limit, 50), 1), 100);
  v_off int := greatest(coalesce(p_offset, 0), 0);
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  return (
    select coalesce(jsonb_agg(jsonb_build_object(
      'user_id', b.user_id, 'display_name', b.display_name, 'username', b.username,
      'avatar_url', b.avatar_url) order by b.display_name), '[]'::jsonb)
    from (
      select p.id as user_id, p.display_name, p.username, p.avatar_url
      from public.blocks b
      join public.profiles p on p.id = b.blocked_id
      where b.blocker_id = v_uid
      order by p.display_name
      limit v_lim offset v_off
    ) b
  );
end;
$$;

create or replace function public.rpc_get_tester_emails(p_app_id uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  if not exists (select 1 from public.apps a where a.id = p_app_id) then perform public.fn_raise('not_found'); end if;
  if not public.fn_owns_app(p_app_id) then perform public.fn_raise('forbidden'); end if;

  return (
    select coalesce(jsonb_agg(jsonb_build_object(
      'tester_id', t.tester_id, 'display_name', t.display_name, 'play_email', t.play_email
    ) order by t.joined_at), '[]'::jsonb)
    from (
      select e.tester_id, p.display_name, pp.play_email, e.joined_at
      from public.app_testers e
      join public.profiles p on p.id = e.tester_id
      left join public.profile_private pp on pp.user_id = e.tester_id
      where e.app_id = p_app_id
        and e.status in ('joined', 'completed')
        and pp.play_email is not null
      order by e.joined_at
      limit 200
    ) t
  );
end;
$$;

-- ------------------------------------------------------------ 6. Grants
revoke execute on function public.rpc_get_app_progress(uuid) from public, anon;
grant execute on function public.rpc_get_app_progress(uuid) to authenticated;

revoke execute on function public.rpc_get_swap_hub(text, int, int) from public, anon;
grant execute on function public.rpc_get_swap_hub(text, int, int) to authenticated;

revoke execute on function public.rpc_get_leaderboard(text, int, int) from public, anon;
grant execute on function public.rpc_get_leaderboard(text, int, int) to authenticated;

revoke execute on function public.rpc_get_profile(uuid) from public, anon;
grant execute on function public.rpc_get_profile(uuid) to authenticated;

revoke execute on function public.rpc_get_tester_profile(uuid) from public, anon;
grant execute on function public.rpc_get_tester_profile(uuid) to authenticated;

revoke execute on function public.rpc_list_blocks(int, int) from public, anon;
grant execute on function public.rpc_list_blocks(int, int) to authenticated;

revoke execute on function public.rpc_get_tester_emails(uuid) from public, anon;
grant execute on function public.rpc_get_tester_emails(uuid) to authenticated;
