-- 0030_presence_last_seen_fallback.sql
-- Backfills profiles.last_seen_at for existing users from their latest device/check-in/app activity
-- and ensures Swap Hub, Home, Discover, App Detail, Tester Profile, and Leaderboard always return
-- a concrete last_seen_at timestamp whenever any activity exists.
-- Safe to run multiple times.

-- 1) Ensure helper exists to compute effective last-seen timestamp
create or replace function public.fn_effective_last_seen(p_user_id uuid, p_last_seen timestamptz)
returns timestamptz
language sql
stable
security definer
set search_path = ''
as $$
  select coalesce(
    p_last_seen,
    (
      select greatest(
        (select max(d.last_seen_at) from public.devices d where d.user_id = p_user_id),
        (select max(c.created_at) from public.check_ins c where c.tester_id = p_user_id),
        (select max(coalesce(e.last_opened_at, e.joined_at)) from public.app_testers e where e.tester_id = p_user_id),
        (select max(a.updated_at) from public.apps a where a.owner_id = p_user_id),
        (select greatest(pr.updated_at, pr.created_at) from public.profiles pr where pr.id = p_user_id)
      )
    )
  );
$$;

revoke execute on function public.fn_effective_last_seen(uuid, timestamptz) from public, anon;
grant execute on function public.fn_effective_last_seen(uuid, timestamptz) to authenticated;

-- 2) One-time backfill for all existing profiles whose last_seen_at is still null & default for new profiles
alter table public.profiles
  alter column last_seen_at set default now();

update public.profiles p
   set last_seen_at = public.fn_effective_last_seen(p.id, p.last_seen_at)
 where p.last_seen_at is null;

-- 3) Update rpc_get_swap_hub to use fn_effective_last_seen for candidates & swap partners
create or replace function public.rpc_get_swap_hub(p_q text default null)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_today date := public.fn_today();
  v_required int := public.fn_config_int('required_days');
  v_q text := nullif(btrim(p_q), '');
  v_karma int := 0;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  update public.profiles set last_seen_at = now() where id = v_uid;
  perform public.fn_sync_swap_completions(v_uid);

  select coalesce(p.karma, 0) into v_karma from public.profiles p where p.id = v_uid;

  return jsonb_build_object(
    'my_karma', v_karma,
    'required_days', v_required,
    'completed_swaps_count', (
      select count(*)::int from public.swap_requests s
      where s.status = 'completed' and (s.requester_id = v_uid or s.target_id = v_uid)
    ),
    'my_apps', (
      select coalesce(jsonb_agg(jsonb_build_object(
        'id', a.id,
        'name', a.name,
        'icon_url', a.icon_url,
        'status', a.status,
        'testers_needed', a.testers_needed,
        'spots_left', public.fn_spots_left(a.id),
        'joined_count', (select count(*)::int from public.app_testers e where e.app_id = a.id and e.status in ('joined', 'completed'))
      ) order by a.created_at desc), '[]'::jsonb)
      from public.apps a
      where a.owner_id = v_uid and a.status in ('recruiting', 'testing')
    ),
    'candidates', (
      select coalesce(jsonb_agg(c), '[]'::jsonb)
      from (
        select
          a.id as app_id,
          a.name as app_name,
          a.icon_url,
          a.category,
          a.status,
          a.testers_needed,
          public.fn_spots_left(a.id) as spots_left,
          (select count(*)::int from public.app_testers e where e.app_id = a.id and e.status in ('joined', 'completed')) as joined_count,
          p.id as owner_id,
          p.display_name as owner_name,
          p.username as owner_username,
          p.avatar_url as owner_avatar,
          p.karma as owner_karma,
          public.fn_is_online(public.fn_effective_last_seen(p.id, p.last_seen_at)) as is_online,
          public.fn_effective_last_seen(p.id, p.last_seen_at) as last_seen_at,
          exists (select 1 from public.check_ins ci where ci.tester_id = p.id and ci.day = v_today) as active_today,
          exists (
            select 1
            from public.app_testers te
            join public.apps ma on ma.id = te.app_id
            where ma.owner_id = v_uid
              and te.tester_id = p.id
              and te.status in ('joined', 'completed')
          ) as owner_testing_mine
        from public.apps a
        join public.profiles p on p.id = a.owner_id
        where a.status in ('recruiting', 'testing')
          and a.owner_id <> v_uid
          and public.fn_spots_left(a.id) > 0
          and not public.fn_is_blocked(v_uid, p.id)
          and (v_q is null or a.name ilike '%' || v_q || '%' or p.display_name ilike '%' || v_q || '%' or coalesce(p.username::text, '') ilike '%' || v_q || '%')
          and not exists (
            select 1 from public.swap_requests s
            where s.status in ('pending', 'active')
              and ((s.requester_id = v_uid and s.target_app_id = a.id)
                or (s.target_id = v_uid and s.requester_app_id = a.id))
          )
        order by
          public.fn_is_online(public.fn_effective_last_seen(p.id, p.last_seen_at)) desc,
          exists (select 1 from public.check_ins ci where ci.tester_id = p.id and ci.day = v_today) desc,
          public.fn_effective_last_seen(p.id, p.last_seen_at) desc nulls last,
          p.karma desc,
          public.fn_spots_left(a.id) desc,
          a.listed_at desc nulls last
        limit 40
      ) c
    ),
    'incoming', (
      select coalesce(jsonb_agg(jsonb_build_object(
        'id', s.id,
        'status', s.status,
        'note', s.note,
        'karma_reward', s.karma_reward,
        'created_at', s.created_at,
        'partner_id', p.id,
        'partner_name', p.display_name,
        'partner_username', p.username,
        'partner_avatar', p.avatar_url,
        'partner_karma', p.karma,
        'partner_is_online', public.fn_is_online(public.fn_effective_last_seen(p.id, p.last_seen_at)),
        'partner_last_seen_at', public.fn_effective_last_seen(p.id, p.last_seen_at),
        'my_app_id', ta.id,
        'my_app_name', ta.name,
        'my_app_icon', ta.icon_url,
        'partner_app_id', ra.id,
        'partner_app_name', ra.name,
        'partner_app_icon', ra.icon_url,
        'partner_app_pkg', ra.package_name
      ) order by public.fn_is_online(public.fn_effective_last_seen(p.id, p.last_seen_at)) desc, s.created_at desc), '[]'::jsonb)
      from public.swap_requests s
      join public.profiles p on p.id = s.requester_id
      join public.apps ra on ra.id = s.requester_app_id
      join public.apps ta on ta.id = s.target_app_id
      where s.target_id = v_uid and s.status = 'pending'
    ),
    'outgoing', (
      select coalesce(jsonb_agg(jsonb_build_object(
        'id', s.id,
        'status', s.status,
        'note', s.note,
        'karma_reward', s.karma_reward,
        'created_at', s.created_at,
        'partner_id', p.id,
        'partner_name', p.display_name,
        'partner_username', p.username,
        'partner_avatar', p.avatar_url,
        'partner_karma', p.karma,
        'partner_is_online', public.fn_is_online(public.fn_effective_last_seen(p.id, p.last_seen_at)),
        'partner_last_seen_at', public.fn_effective_last_seen(p.id, p.last_seen_at),
        'my_app_id', ra.id,
        'my_app_name', ra.name,
        'my_app_icon', ra.icon_url,
        'partner_app_id', ta.id,
        'partner_app_name', ta.name,
        'partner_app_icon', ta.icon_url,
        'partner_app_pkg', ta.package_name
      ) order by public.fn_is_online(public.fn_effective_last_seen(p.id, p.last_seen_at)) desc, s.created_at desc), '[]'::jsonb)
      from public.swap_requests s
      join public.profiles p on p.id = s.target_id
      join public.apps ra on ra.id = s.requester_app_id
      join public.apps ta on ta.id = s.target_app_id
      where s.requester_id = v_uid and s.status = 'pending'
    ),
    'active', (
      select coalesce(jsonb_agg(jsonb_build_object(
        'id', s.id,
        'status', s.status,
        'karma_reward', s.karma_reward,
        'karma_awarded', s.karma_awarded,
        'accepted_at', s.accepted_at,
        'required_days', v_required,
        'partner_id', partner_p.id,
        'partner_name', partner_p.display_name,
        'partner_username', partner_p.username,
        'partner_avatar', partner_p.avatar_url,
        'partner_karma', partner_p.karma,
        'partner_is_online', public.fn_is_online(public.fn_effective_last_seen(partner_p.id, partner_p.last_seen_at)),
        'partner_last_seen_at', public.fn_effective_last_seen(partner_p.id, partner_p.last_seen_at),
        'my_app_id', my_app.id,
        'my_app_name', my_app.name,
        'my_app_icon', my_app.icon_url,
        'partner_app_id', partner_app.id,
        'partner_app_name', partner_app.name,
        'partner_app_icon', partner_app.icon_url,
        'partner_app_pkg', partner_app.package_name,
        'my_days_done', coalesce((
          select count(*)::int from public.check_ins c
          join public.app_testers e on e.id = c.enrollment_id
          where e.app_id = partner_app.id and e.tester_id = v_uid
        ), 0),
        'my_installed', coalesce((
          select e.installed_verified from public.app_testers e
          where e.app_id = partner_app.id and e.tester_id = v_uid
        ), false),
        'my_checked_today', exists (
          select 1 from public.check_ins c
          join public.app_testers e on e.id = c.enrollment_id
          where e.app_id = partner_app.id and e.tester_id = v_uid and c.day = v_today
        ),
        'partner_days_done', coalesce((
          select count(*)::int from public.check_ins c
          join public.app_testers e on e.id = c.enrollment_id
          where e.app_id = my_app.id and e.tester_id = partner_p.id
        ), 0),
        'partner_installed', coalesce((
          select e.installed_verified from public.app_testers e
          where e.app_id = my_app.id and e.tester_id = partner_p.id
        ), false),
        'partner_checked_today', exists (
          select 1 from public.check_ins c
          join public.app_testers e on e.id = c.enrollment_id
          where e.app_id = my_app.id and e.tester_id = partner_p.id and c.day = v_today
        )
      ) order by public.fn_is_online(public.fn_effective_last_seen(partner_p.id, partner_p.last_seen_at)) desc, s.accepted_at desc nulls last), '[]'::jsonb)
      from public.swap_requests s
      join public.profiles partner_p on partner_p.id = case when s.requester_id = v_uid then s.target_id else s.requester_id end
      join public.apps my_app on my_app.id = case when s.requester_id = v_uid then s.requester_app_id else s.target_app_id end
      join public.apps partner_app on partner_app.id = case when s.requester_id = v_uid then s.target_app_id else s.requester_app_id end
      where s.status = 'active' and (s.requester_id = v_uid or s.target_id = v_uid)
    ),
    'completed', (
      select coalesce(jsonb_agg(jsonb_build_object(
        'id', s.id,
        'status', s.status,
        'karma_reward', s.karma_reward,
        'karma_awarded', s.karma_awarded,
        'completed_at', s.completed_at,
        'partner_id', partner_p.id,
        'partner_name', partner_p.display_name,
        'partner_username', partner_p.username,
        'partner_avatar', partner_p.avatar_url,
        'partner_karma', partner_p.karma,
        'partner_is_online', public.fn_is_online(public.fn_effective_last_seen(partner_p.id, partner_p.last_seen_at)),
        'partner_last_seen_at', public.fn_effective_last_seen(partner_p.id, partner_p.last_seen_at),
        'my_app_id', my_app.id,
        'my_app_name', my_app.name,
        'my_app_icon', my_app.icon_url,
        'partner_app_id', partner_app.id,
        'partner_app_name', partner_app.name,
        'partner_app_icon', partner_app.icon_url,
        'partner_app_pkg', partner_app.package_name
      ) order by s.completed_at desc nulls last), '[]'::jsonb)
      from public.swap_requests s
      join public.profiles partner_p on partner_p.id = case when s.requester_id = v_uid then s.target_id else s.requester_id end
      join public.apps my_app on my_app.id = case when s.requester_id = v_uid then s.requester_app_id else s.target_app_id end
      join public.apps partner_app on partner_app.id = case when s.requester_id = v_uid then s.target_app_id else s.requester_app_id end
      where s.status = 'completed' and (s.requester_id = v_uid or s.target_id = v_uid)
      limit 25
    )
  );
end;
$$;
