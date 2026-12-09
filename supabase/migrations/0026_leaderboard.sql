-- 0026_leaderboard.sql
-- Gamified community leaderboard RPC:
--   - Ranks top app testers by XP, reciprocity streaks, and mutual test-backs
--   - Returns the signed-in user's live rank summary ("me")
--   - Includes "test_back_recommendations" (developers testing your app whose apps you can test back)
-- Safe to run multiple times.

create or replace function public.fn_user_streak(p_user_id uuid)
returns int
language sql
stable
security definer
set search_path = ''
as $$
  select coalesce(max(i.len) filter (where i.last_day >= public.fn_today() - 1), 0)::int
  from (
    select count(*) as len, max(d.day) as last_day
    from (
      select uniq_days.day,
             uniq_days.day - (row_number() over (order by uniq_days.day))::int as grp
      from (
        select distinct c.day
        from public.check_ins c
        where c.tester_id = p_user_id
      ) uniq_days
    ) d
    group by d.grp
  ) i;
$$;

create or replace function public.rpc_get_leaderboard(
  p_filter text default 'all',
  p_limit int default 50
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
  v_lim int := least(greatest(coalesce(p_limit, 50), 1), 100);
  v_today date := public.fn_today();
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  return (
    with stats as (
      select
        p.id as user_id,
        p.display_name,
        p.username,
        p.avatar_url,
        p.karma,
        p.created_at,
        public.fn_user_streak(p.id) as streak,
        coalesce((
          select max(public.fn_current_streak(e.id))
          from public.app_testers e
          where e.tester_id = p.id and e.status in ('joined', 'completed')
        ), 0)::int as best_app_streak,
        (select count(*)::int from public.app_testers e where e.tester_id = p.id and e.status = 'completed') as apps_completed,
        (select count(*)::int from public.app_testers e where e.tester_id = p.id and e.status = 'joined') as active_tests,
        (select count(*)::int from public.check_ins c where c.tester_id = p.id) as total_check_ins,
        exists (select 1 from public.check_ins c where c.tester_id = p.id and c.day = v_today) as active_today,
        (
          select count(distinct peer_apps.owner_id)::int
          from public.app_testers my_e
          join public.apps peer_apps on peer_apps.id = my_e.app_id
          where my_e.tester_id = p.id
            and my_e.status in ('joined', 'completed')
            and exists (
              select 1
              from public.app_testers their_e
              join public.apps my_apps on my_apps.id = their_e.app_id
              where my_apps.owner_id = p.id
                and their_e.tester_id = peer_apps.owner_id
                and their_e.status in ('joined', 'completed')
            )
        ) as test_backs
      from public.profiles p
      where (p.is_public or p.id = v_uid)
        and (p.id = v_uid or not public.fn_is_blocked(v_uid, p.id))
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
            sc.created_at asc
        )::int as rank,
        lag(
          karma * 25 + streak * 15 + apps_completed * 100 + test_backs * 40 + total_check_ins * 5
        ) over (
          order by
            case
              when v_filter = 'streaks' then sc.streak
              when v_filter = 'test_backs' then sc.test_backs
              else sc.xp
            end desc,
            sc.xp desc,
            sc.streak desc,
            sc.total_check_ins desc,
            sc.created_at asc
        ) as prev_xp
      from scored sc
    )
    select jsonb_build_object(
      'filter', v_filter,
      'total_testers', (select count(*)::int from ranked),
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
          'tier', r.tier,
          'is_me', (r.user_id = v_uid)
        ) order by r.rank), '[]'::jsonb)
        from (select * from ranked order by rank limit v_lim) r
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
            public.fn_spots_left(a.id) as spots_left,
            (select count(*)::int from public.app_testers e2 where e2.app_id = a.id and e2.status in ('joined', 'completed')) as joined_count,
            o.id as owner_id,
            o.display_name as owner_name,
            o.avatar_url as owner_avatar
          from public.app_testers their_e
          join public.apps my_app on my_app.id = their_e.app_id and my_app.owner_id = v_uid
          join public.apps a on a.owner_id = their_e.tester_id and a.status = 'recruiting'
          join public.profiles o on o.id = a.owner_id
          where their_e.status in ('joined', 'completed')
            and their_e.tester_id <> v_uid
            and not public.fn_is_blocked(v_uid, o.id)
            and not exists (
              select 1 from public.app_testers mine
              where mine.app_id = a.id and mine.tester_id = v_uid and mine.status in ('joined', 'completed')
            )
          order by a.id, public.fn_spots_left(a.id) desc, a.listed_at desc nulls last
          limit 5
        ) tb
      )
    )
  );
end;
$$;

revoke execute on function public.fn_user_streak(uuid) from public, anon, authenticated;
revoke execute on function public.rpc_get_leaderboard(text, int) from public, anon;
grant execute on function public.rpc_get_leaderboard(text, int) to authenticated;
