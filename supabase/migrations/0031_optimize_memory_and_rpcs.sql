-- 0031_optimize_memory_and_rpcs.sql
-- Reduces PostgreSQL CPU, RAM (work_mem/shared_buffers), MVCC bloat, and Realtime overhead:
--   1) Adds covering indexes for block lookups & today's active check-ins
--   2) Throttles profiles.last_seen_at writes (>= 90s interval) to avoid MVCC dead-tuple churn
--   3) Replaces 5-subquery fn_effective_last_seen loops in rpc_get_swap_hub with direct p.last_seen_at
--   4) Pre-aggregates counts via LATERAL / CTEs in rpc_get_home, rpc_discover, rpc_get_swap_hub, rpc_get_leaderboard
-- Safe to run multiple times.

-- ------------------------------------------------------------ 1. Missing hot-path indexes
create index if not exists blocks_blocker_blocked_idx on public.blocks (blocker_id, blocked_id);
create index if not exists blocks_blocked_blocker_idx on public.blocks (blocked_id, blocker_id);
create index if not exists check_ins_day_tester_idx   on public.check_ins (day, tester_id);
create index if not exists swap_requests_status_idx   on public.swap_requests (status) where status in ('pending', 'active');

-- ------------------------------------------------------------ 2. Lightweight presence helpers
create or replace function public.fn_is_online(p_last_seen timestamptz)
returns boolean
language sql
stable
set search_path = ''
as $$
  select p_last_seen is not null and p_last_seen >= now() - interval '5 minutes';
$$;

-- Backfill any remaining nulls once so runtime queries can read profiles.last_seen_at directly
update public.profiles p
   set last_seen_at = coalesce(p.updated_at, p.created_at, now())
 where p.last_seen_at is null;

-- Keep signature compatible while removing the 5-subquery security-definer bottleneck
create or replace function public.fn_effective_last_seen(p_user_id uuid, p_last_seen timestamptz)
returns timestamptz
language sql
stable
set search_path = ''
as $$
  select coalesce(p_last_seen, (select pr.last_seen_at from public.profiles pr where pr.id = p_user_id));
$$;

-- Throttle presence writes to at most once every 90 seconds per user
create or replace function public.fn_touch_presence(p_user_id uuid)
returns timestamptz
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_now timestamptz := now();
  v_seen timestamptz;
begin
  update public.profiles p
     set last_seen_at = v_now
   where p.id = p_user_id
     and (p.last_seen_at is null or p.last_seen_at < v_now - interval '90 seconds')
  returning p.last_seen_at into v_seen;

  if v_seen is null then
    select p.last_seen_at into v_seen from public.profiles p where p.id = p_user_id;
  end if;

  return coalesce(v_seen, v_now);
end;
$$;

create or replace function public.rpc_ping_presence()
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_seen timestamptz;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  v_seen := public.fn_touch_presence(v_uid);
  return jsonb_build_object(
    'last_seen_at', v_seen,
    'is_online', true
  );
end;
$$;

-- ------------------------------------------------------------ 3. Update write RPCs to use throttled presence
create or replace function public.rpc_request_swap(
  p_requester_app_id uuid,
  p_target_app_id uuid,
  p_note text default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_req_app public.apps;
  v_tgt_app public.apps;
  v_swap public.swap_requests;
  v_req_name text;
  v_note text := nullif(btrim(p_note), '');
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  if p_requester_app_id is null or p_target_app_id is null or p_requester_app_id = p_target_app_id then
    perform public.fn_raise('invalid_input', 'apps');
  end if;

  perform public.fn_touch_presence(v_uid);

  select * into v_req_app from public.apps where id = p_requester_app_id;
  if not found then perform public.fn_raise('not_found'); end if;
  if v_req_app.owner_id <> v_uid then perform public.fn_raise('forbidden'); end if;
  if v_req_app.status not in ('recruiting', 'testing') then perform public.fn_raise('app_not_open'); end if;

  select * into v_tgt_app from public.apps where id = p_target_app_id;
  if not found or v_tgt_app.status = 'draft' then perform public.fn_raise('not_found'); end if;
  if v_tgt_app.owner_id = v_uid then perform public.fn_raise('own_app'); end if;
  if public.fn_is_blocked(v_uid, v_tgt_app.owner_id) then perform public.fn_raise('blocked'); end if;
  if v_tgt_app.status not in ('recruiting', 'testing') then perform public.fn_raise('app_not_open'); end if;

  if exists (
    select 1 from public.swap_requests s
    where least(s.requester_app_id, s.target_app_id) = least(p_requester_app_id, p_target_app_id)
      and greatest(s.requester_app_id, s.target_app_id) = greatest(p_requester_app_id, p_target_app_id)
      and s.status in ('pending', 'active')
  ) then
    perform public.fn_raise('swap_already_exists');
  end if;

  begin
    insert into public.swap_requests (requester_id, target_id, requester_app_id, target_app_id, note, karma_reward)
    values (v_uid, v_tgt_app.owner_id, p_requester_app_id, p_target_app_id, left(v_note, 200), 3)
    returning * into v_swap;
  exception
    when unique_violation then perform public.fn_raise('swap_already_exists');
    when check_violation then perform public.fn_raise('invalid_input', 'note');
  end;

  select p.display_name into v_req_name from public.profiles p where p.id = v_uid;

  perform public.fn_notify(
    v_tgt_app.owner_id,
    'swap_request',
    'New Swap Test request',
    coalesce(v_req_name, 'A developer') || ' wants to swap test ' ||
      v_req_app.name || ' ↔ ' || v_tgt_app.name || ' (+' || v_swap.karma_reward || ' karma on completion).',
    jsonb_build_object(
      'route', 'swaps',
      'swap_id', v_swap.id,
      'app_id', p_requester_app_id,
      'tester_id', v_uid
    )
  );

  return to_jsonb(v_swap);
end;
$$;

create or replace function public.rpc_respond_swap(
  p_swap_id uuid,
  p_action text
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_swap public.swap_requests;
  v_action text := lower(btrim(coalesce(p_action, '')));
  v_req_app public.apps;
  v_tgt_app public.apps;
  v_actor_name text;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  if v_action not in ('accept', 'decline', 'cancel') then
    perform public.fn_raise('invalid_input', 'action');
  end if;

  perform public.fn_touch_presence(v_uid);

  select * into v_swap from public.swap_requests where id = p_swap_id for update;
  if not found then perform public.fn_raise('not_found'); end if;
  if v_swap.status <> 'pending' then perform public.fn_raise('swap_not_pending'); end if;

  if v_action = 'cancel' then
    if v_swap.requester_id <> v_uid then perform public.fn_raise('forbidden'); end if;
    update public.swap_requests set status = 'cancelled' where id = p_swap_id returning * into v_swap;
    return to_jsonb(v_swap);
  end if;

  if v_swap.target_id <> v_uid then perform public.fn_raise('forbidden'); end if;

  select p.display_name into v_actor_name from public.profiles p where p.id = v_uid;
  select * into v_req_app from public.apps where id = v_swap.requester_app_id;
  select * into v_tgt_app from public.apps where id = v_swap.target_app_id;

  if v_action = 'decline' then
    update public.swap_requests set status = 'declined' where id = p_swap_id returning * into v_swap;
    perform public.fn_notify(
      v_swap.requester_id,
      'swap_declined',
      'Swap request declined',
      coalesce(v_actor_name, 'The developer') || ' declined your swap request for ' || v_tgt_app.name || '.',
      jsonb_build_object('route', 'swaps', 'swap_id', v_swap.id)
    );
    return to_jsonb(v_swap);
  end if;

  if public.fn_is_blocked(v_swap.requester_id, v_swap.target_id) then
    perform public.fn_raise('blocked');
  end if;

  perform 1 from public.apps a
  where a.id in (v_swap.requester_app_id, v_swap.target_app_id)
  order by a.id
  for update;

  perform public.fn_enroll_for_swap(v_swap.requester_app_id, v_swap.target_id);
  perform public.fn_enroll_for_swap(v_swap.target_app_id, v_swap.requester_id);

  update public.swap_requests
     set status = 'active',
         accepted_at = now()
   where id = p_swap_id
  returning * into v_swap;

  perform public.fn_notify(
    v_swap.requester_id,
    'swap_accepted',
    'Swap test accepted!',
    coalesce(v_actor_name, 'Your partner') || ' accepted your swap (' ||
      v_req_app.name || ' ↔ ' || v_tgt_app.name || '). Check in daily to earn +' || v_swap.karma_reward || ' karma!',
    jsonb_build_object('route', 'swaps', 'swap_id', v_swap.id, 'app_id', v_swap.target_app_id, 'tester_id', v_uid)
  );

  perform public.fn_sync_swap_completions(v_uid);
  select * into v_swap from public.swap_requests where id = p_swap_id;
  return to_jsonb(v_swap);
end;
$$;

create or replace function public.rpc_check_in(p_app_id uuid, p_note text default null)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_enr public.app_testers;
  v_app public.apps;
  v_today date := public.fn_today();
  v_required int := public.fn_config_int('required_days');
  v_inserted int;
  v_days_done int;
  v_days_left int;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  perform public.fn_touch_presence(v_uid);

  select * into v_enr from public.app_testers e
  where e.app_id = p_app_id and e.tester_id = v_uid and e.status = 'joined';
  if not found then perform public.fn_raise('not_enrolled'); end if;

  select * into v_app from public.apps a where a.id = p_app_id;
  if v_app.status not in ('recruiting', 'testing') then perform public.fn_raise('app_not_open'); end if;

  begin
    insert into public.check_ins (enrollment_id, day, note)
    values (v_enr.id, v_today, nullif(btrim(p_note), ''))
    on conflict (enrollment_id, day) do nothing;
    get diagnostics v_inserted = row_count;
  exception
    when check_violation then perform public.fn_raise('invalid_input', 'note');
  end;

  update public.app_testers set missed_streak = 0 where id = v_enr.id and missed_streak <> 0;

  select count(*) into v_days_done from public.check_ins c where c.enrollment_id = v_enr.id;
  v_days_left := v_required - v_days_done;

  if v_inserted > 0 and v_days_left in (1, 2) then
    if not exists (
      select 1 from public.notifications n
      where n.user_id = v_uid
        and n.type = 'session_nearing_complete'
        and n.data ->> 'app_id' = p_app_id::text
        and (n.data ->> 'days_left')::int = v_days_left
    ) then
      perform public.fn_notify(
        v_uid,
        'session_nearing_complete',
        case when v_days_left = 1 then 'Final day tomorrow!' else '14-day test almost done' end,
        case when v_days_left = 1
          then v_app.name || ': Day ' || v_days_done || '/' || v_required || ' complete — only 1 day left!'
          else 'You hit Day ' || v_days_done || '/' || v_required || ' on ' || v_app.name || '. Just 2 days left!'
        end,
        jsonb_build_object(
          'route', 'app/' || p_app_id,
          'app_id', p_app_id,
          'days_done', v_days_done,
          'days_left', v_days_left,
          'required_days', v_required
        )
      );
    end if;
  end if;

  perform public.fn_sync_swap_completions(v_uid);

  return jsonb_build_object(
    'day',        v_today,
    'already',    v_inserted = 0,
    'streak',     public.fn_current_streak(v_enr.id),
    'days_done',  v_days_done
  );
end;
$$;

-- ------------------------------------------------------------ 4. Optimized rpc_get_swap_hub
create or replace function public.rpc_get_swap_hub(p_q text default null)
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
  v_karma int := 0;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  perform public.fn_touch_presence(v_uid);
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
        'spots_left', greatest(a.testers_needed - o.joined_count, 0),
        'joined_count', o.joined_count
      ) order by a.created_at desc), '[]'::jsonb)
      from public.apps a
      cross join lateral (
        select count(*)::int as joined_count
        from public.app_testers e
        where e.app_id = a.id and e.status in ('joined', 'completed')
      ) o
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
        order by
          (p.last_seen_at is not null and p.last_seen_at >= v_cutoff) desc,
          act.active_today desc,
          p.last_seen_at desc nulls last,
          p.karma desc,
          (a.testers_needed - o.joined_count) desc,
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
        'partner_is_online', (p.last_seen_at is not null and p.last_seen_at >= v_cutoff),
        'partner_last_seen_at', p.last_seen_at,
        'my_app_id', ta.id,
        'my_app_name', ta.name,
        'my_app_icon', ta.icon_url,
        'partner_app_id', ra.id,
        'partner_app_name', ra.name,
        'partner_app_icon', ra.icon_url,
        'partner_app_pkg', ra.package_name
      ) order by (p.last_seen_at is not null and p.last_seen_at >= v_cutoff) desc, s.created_at desc), '[]'::jsonb)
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
        'partner_is_online', (p.last_seen_at is not null and p.last_seen_at >= v_cutoff),
        'partner_last_seen_at', p.last_seen_at,
        'my_app_id', ra.id,
        'my_app_name', ra.name,
        'my_app_icon', ra.icon_url,
        'partner_app_id', ta.id,
        'partner_app_name', ta.name,
        'partner_app_icon', ta.icon_url,
        'partner_app_pkg', ta.package_name
      ) order by (p.last_seen_at is not null and p.last_seen_at >= v_cutoff) desc, s.created_at desc), '[]'::jsonb)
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
        'partner_is_online', (partner_p.last_seen_at is not null and partner_p.last_seen_at >= v_cutoff),
        'partner_last_seen_at', partner_p.last_seen_at,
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
      ) order by (partner_p.last_seen_at is not null and partner_p.last_seen_at >= v_cutoff) desc, s.accepted_at desc nulls last), '[]'::jsonb)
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
        'partner_is_online', (partner_p.last_seen_at is not null and partner_p.last_seen_at >= v_cutoff),
        'partner_last_seen_at', partner_p.last_seen_at,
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

-- ------------------------------------------------------------ 5. Optimized rpc_get_home, rpc_discover, rpc_get_leaderboard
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
  v_cutoff timestamptz := now() - interval '5 minutes';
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
    'pending_swaps_count', (select count(*)::int from public.swap_requests s where s.target_id = v_uid and s.status = 'pending'),
    'active_swaps_count', (select count(*)::int from public.swap_requests s where s.status = 'active' and (s.requester_id = v_uid or s.target_id = v_uid)),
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
               greatest(a.testers_needed - o.opted_in, 0) as spots_left,
               o.opted_in,
               p.display_name as owner_name, p.karma as owner_karma,
               act.active_today as owner_active_today,
               (p.last_seen_at is not null and p.last_seen_at >= v_cutoff) as owner_is_online,
               p.last_seen_at as owner_last_seen_at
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
        where a.status = 'recruiting' and a.owner_id <> v_uid
          and not exists (
            select 1 from public.blocks b
            where (b.blocker_id = v_uid and b.blocked_id = a.owner_id)
               or (b.blocker_id = a.owner_id and b.blocked_id = v_uid)
          )
          and not exists (select 1 from public.app_testers e
                          where e.app_id = a.id and e.tester_id = v_uid and e.status in ('joined', 'completed'))
        order by (p.last_seen_at is not null and p.last_seen_at >= v_cutoff) desc,
                 act.active_today desc,
                 p.karma desc, a.listed_at desc nulls last
        limit 5) t),
    'unread_count', (select count(*) from public.notifications n where n.user_id = v_uid and n.read_at is null)
  );
end;
$$;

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
             p.display_name as owner_name, p.avatar_url as owner_avatar, p.karma as owner_karma,
             act.active_today as owner_active_today,
             (p.last_seen_at is not null and p.last_seen_at >= v_cutoff) as owner_is_online,
             p.last_seen_at as owner_last_seen_at,
             (select e.status from public.app_testers e
               where e.app_id = a.id and e.tester_id = v_uid) as my_status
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
  v_cutoff timestamptz := now() - interval '5 minutes';
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  return (
    with
    enr_agg as (
      select
        e.tester_id,
        count(*) filter (where e.status = 'completed')::int as apps_completed,
        count(*) filter (where e.status = 'joined')::int as active_tests
      from public.app_testers e
      where e.status in ('joined', 'completed')
      group by e.tester_id
    ),
    ci_agg as (
      select
        c.tester_id,
        count(*)::int as total_check_ins,
        bool_or(c.day = v_today) as active_today
      from public.check_ins c
      group by c.tester_id
    ),
    tb_agg as (
      select
        my_e.tester_id as user_id,
        count(distinct peer_apps.owner_id)::int as test_backs
      from public.app_testers my_e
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
      from public.profiles p
      left join enr_agg ea on ea.tester_id = p.id
      left join ci_agg ci on ci.tester_id = p.id
      left join tb_agg tb on tb.user_id = p.id
      where (p.is_public or p.id = v_uid)
        and (p.id = v_uid or not exists (
          select 1 from public.blocks b
          where (b.blocker_id = v_uid and b.blocked_id = p.id)
             or (b.blocker_id = p.id and b.blocked_id = v_uid)
        ))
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

-- ------------------------------------------------------------ 6. Permissions
revoke execute on function public.fn_touch_presence(uuid) from public, anon, authenticated;
revoke execute on function public.fn_is_online(timestamptz) from public, anon;
grant execute on function public.fn_is_online(timestamptz) to authenticated;
revoke execute on function public.fn_effective_last_seen(uuid, timestamptz) from public, anon;
grant execute on function public.fn_effective_last_seen(uuid, timestamptz) to authenticated;
revoke execute on function public.rpc_ping_presence() from public, anon;
grant execute on function public.rpc_ping_presence() to authenticated;
grant execute on function public.rpc_get_swap_hub(text) to authenticated;
grant execute on function public.rpc_get_home() to authenticated;
grant execute on function public.rpc_discover(text, text, int, int) to authenticated;
grant execute on function public.rpc_get_leaderboard(text, int) to authenticated;
grant execute on function public.rpc_request_swap(uuid, uuid, text) to authenticated;
grant execute on function public.rpc_respond_swap(uuid, text) to authenticated;
grant execute on function public.rpc_check_in(uuid, text) to authenticated;
