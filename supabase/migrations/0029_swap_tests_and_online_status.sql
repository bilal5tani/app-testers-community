-- 0029_swap_tests_and_online_status.sql
-- 1) Live user/developer online status (profiles.last_seen_at + rpc_ping_presence + fn_is_online)
-- 2) Mutual 1-to-1 Swap Test system (swap_requests table, RLS, Realtime, request/respond/sync RPCs)
-- 3) Online developers prioritized first in Swap Hub, Discover, and Home; +3 Karma bonus when swap completes
-- Safe to run multiple times.

-- ------------------------------------------------------------ 1. Presence column & helper
alter table public.profiles
  add column if not exists last_seen_at timestamptz;

create index if not exists profiles_last_seen_idx on public.profiles (last_seen_at desc nulls last);

create or replace function public.fn_is_online(p_last_seen timestamptz)
returns boolean
language sql
stable
set search_path = ''
as $$
  select p_last_seen is not null and p_last_seen >= now() - interval '5 minutes';
$$;

create or replace function public.rpc_ping_presence()
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_now timestamptz := now();
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  update public.profiles p
     set last_seen_at = v_now
   where p.id = v_uid;

  return jsonb_build_object(
    'last_seen_at', v_now,
    'is_online', true
  );
end;
$$;

-- ------------------------------------------------------------ 2. Swap requests table & RLS
create table if not exists public.swap_requests (
  id               uuid primary key default gen_random_uuid(),
  requester_id     uuid not null references public.profiles (id) on delete cascade,
  target_id        uuid not null references public.profiles (id) on delete cascade,
  requester_app_id uuid not null references public.apps (id) on delete cascade,
  target_app_id    uuid not null references public.apps (id) on delete cascade,
  status           text not null default 'pending'
                     check (status in ('pending', 'active', 'completed', 'declined', 'cancelled')),
  note             text check (note is null or char_length(note) <= 200),
  karma_reward     int not null default 3 check (karma_reward >= 0),
  karma_awarded    boolean not null default false,
  accepted_at      timestamptz,
  completed_at     timestamptz,
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now(),
  constraint swap_not_self check (requester_id <> target_id),
  constraint swap_apps_different check (requester_app_id <> target_app_id)
);

create index if not exists swap_requests_requester_idx on public.swap_requests (requester_id, status, created_at desc);
create index if not exists swap_requests_target_idx    on public.swap_requests (target_id, status, created_at desc);
create unique index if not exists swap_requests_active_pair_idx
  on public.swap_requests (least(requester_app_id, target_app_id), greatest(requester_app_id, target_app_id))
  where status in ('pending', 'active');

drop trigger if exists trg_swap_requests_updated on public.swap_requests;
create trigger trg_swap_requests_updated
  before update on public.swap_requests
  for each row execute function public.set_updated_at();

alter table public.swap_requests enable row level security;

drop policy if exists swap_requests_select on public.swap_requests;
create policy swap_requests_select on public.swap_requests for select to authenticated
  using (requester_id = (select auth.uid()) or target_id = (select auth.uid()));

grant select on public.swap_requests to authenticated;

do $$
begin
  if not exists (
    select 1 from pg_publication_tables
    where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'swap_requests'
  ) then
    alter publication supabase_realtime add table public.swap_requests;
  end if;
end $$;

-- ------------------------------------------------------------ 3. Internal helper: complete eligible active swaps & award karma
create or replace function public.fn_sync_swap_completions(p_user_id uuid default null)
returns int
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_required int := public.fn_config_int('required_days');
  r record;
  v_req_done boolean;
  v_tgt_done boolean;
  v_count int := 0;
begin
  for r in
    select s.*,
           ra.name as requester_app_name,
           ta.name as target_app_name
    from public.swap_requests s
    join public.apps ra on ra.id = s.requester_app_id
    join public.apps ta on ta.id = s.target_app_id
    where s.status = 'active'
      and not s.karma_awarded
      and (p_user_id is null or s.requester_id = p_user_id or s.target_id = p_user_id)
    for update of s
  loop
    select exists (
      select 1
      from public.app_testers e
      where e.app_id = r.target_app_id
        and e.tester_id = r.requester_id
        and (
          e.status = 'completed'
          or (
            e.status in ('joined', 'completed')
            and (select count(*) from public.check_ins c where c.enrollment_id = e.id) >= v_required
          )
        )
    ) into v_req_done;

    select exists (
      select 1
      from public.app_testers e
      where e.app_id = r.requester_app_id
        and e.tester_id = r.target_id
        and (
          e.status = 'completed'
          or (
            e.status in ('joined', 'completed')
            and (select count(*) from public.check_ins c where c.enrollment_id = e.id) >= v_required
          )
        )
    ) into v_tgt_done;

    if v_req_done and v_tgt_done then
      update public.swap_requests
         set status = 'completed',
             completed_at = now(),
             karma_awarded = true
       where id = r.id;

      if r.karma_reward > 0 then
        update public.profiles
           set karma = karma + r.karma_reward
         where id in (r.requester_id, r.target_id);
      end if;

      perform public.fn_notify(
        r.requester_id,
        'swap_completed',
        'Swap test complete! +' || r.karma_reward || ' Karma',
        'You and your swap partner finished testing ' || r.requester_app_name || ' ↔ ' || r.target_app_name ||
          '. +' || r.karma_reward || ' karma added!',
        jsonb_build_object('route', 'swaps', 'swap_id', r.id, 'karma_reward', r.karma_reward)
      );

      perform public.fn_notify(
        r.target_id,
        'swap_completed',
        'Swap test complete! +' || r.karma_reward || ' Karma',
        'You and your swap partner finished testing ' || r.target_app_name || ' ↔ ' || r.requester_app_name ||
          '. +' || r.karma_reward || ' karma added!',
        jsonb_build_object('route', 'swaps', 'swap_id', r.id, 'karma_reward', r.karma_reward)
      );

      v_count := v_count + 1;
    end if;
  end loop;

  return v_count;
end;
$$;

-- ------------------------------------------------------------ 4. Internal helper: enroll one tester during swap accept
create or replace function public.fn_enroll_for_swap(p_app_id uuid, p_tester_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_app public.apps;
  v_enr public.app_testers;
  v_taken int;
  v_active int;
begin
  select * into v_app from public.apps where id = p_app_id;
  if not found or v_app.status = 'draft' then perform public.fn_raise('not_found'); end if;
  if v_app.owner_id = p_tester_id then perform public.fn_raise('own_app'); end if;

  select * into v_enr from public.app_testers e
  where e.app_id = p_app_id and e.tester_id = p_tester_id;

  if found then
    if v_enr.status in ('joined', 'completed') then
      return;
    end if;
    if v_enr.status = 'removed' then
      perform public.fn_raise('forbidden');
    end if;
  end if;

  if v_app.status not in ('recruiting', 'testing') then
    perform public.fn_raise('app_not_open');
  end if;

  select count(*) into v_taken from public.app_testers e
  where e.app_id = p_app_id and e.status in ('joined', 'completed');
  if v_taken >= v_app.testers_needed then
    perform public.fn_raise('app_full');
  end if;

  select count(*) into v_active from public.app_testers e
  where e.tester_id = p_tester_id and e.status = 'joined';
  if v_active >= public.fn_config_int('max_active_tests') then
    perform public.fn_raise('too_many_active_tests');
  end if;

  if v_enr.id is null then
    insert into public.app_testers (app_id, tester_id) values (p_app_id, p_tester_id);
  else
    update public.app_testers
       set status = 'joined', joined_at = now(), left_at = null, missed_streak = 0
     where id = v_enr.id;
  end if;

  if v_taken + 1 >= v_app.testers_needed and v_app.status = 'recruiting' then
    update public.apps set status = 'testing' where id = p_app_id;
  end if;
end;
$$;

-- ------------------------------------------------------------ 5. Request & Respond to Swap Tests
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

  update public.profiles set last_seen_at = now() where id = v_uid;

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

  update public.profiles set last_seen_at = now() where id = v_uid;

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

  -- Lock both apps in deterministic UUID order before mutual enrollment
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

-- ------------------------------------------------------------ 6. Swap Test Hub RPC (online users prioritized on top)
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
          public.fn_is_online(p.last_seen_at) as is_online,
          p.last_seen_at,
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
          public.fn_is_online(p.last_seen_at) desc,
          exists (select 1 from public.check_ins ci where ci.tester_id = p.id and ci.day = v_today) desc,
          p.last_seen_at desc nulls last,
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
        'partner_is_online', public.fn_is_online(p.last_seen_at),
        'partner_last_seen_at', p.last_seen_at,
        'my_app_id', ta.id,
        'my_app_name', ta.name,
        'my_app_icon', ta.icon_url,
        'partner_app_id', ra.id,
        'partner_app_name', ra.name,
        'partner_app_icon', ra.icon_url,
        'partner_app_pkg', ra.package_name
      ) order by public.fn_is_online(p.last_seen_at) desc, s.created_at desc), '[]'::jsonb)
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
        'partner_is_online', public.fn_is_online(p.last_seen_at),
        'partner_last_seen_at', p.last_seen_at,
        'my_app_id', ra.id,
        'my_app_name', ra.name,
        'my_app_icon', ra.icon_url,
        'partner_app_id', ta.id,
        'partner_app_name', ta.name,
        'partner_app_icon', ta.icon_url,
        'partner_app_pkg', ta.package_name
      ) order by public.fn_is_online(p.last_seen_at) desc, s.created_at desc), '[]'::jsonb)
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
        'partner_is_online', public.fn_is_online(partner_p.last_seen_at),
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
      ) order by public.fn_is_online(partner_p.last_seen_at) desc, s.accepted_at desc nulls last), '[]'::jsonb)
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
        'partner_is_online', public.fn_is_online(partner_p.last_seen_at),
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

-- ------------------------------------------------------------ 7. Hook swap completion into rpc_check_in & fn_daily_rollover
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

  update public.profiles set last_seen_at = now() where id = v_uid;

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
      v_dropped := v_dropped + 1;
    else
      update public.app_testers set missed_streak = r.missed_streak + 1 where id = r.enr_id;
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

-- ------------------------------------------------------------ 8. Expose online status & swap counts in Home, Discover, App Detail, Leaderboard, Tester Profile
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
               public.fn_spots_left(a.id) as spots_left,
               (select count(*) from public.app_testers e
                 where e.app_id = a.id and e.status in ('joined', 'completed'))::int as opted_in,
               p.display_name as owner_name, p.karma as owner_karma,
               exists (select 1 from public.check_ins c where c.tester_id = a.owner_id and c.day = v_today) as owner_active_today,
               public.fn_is_online(p.last_seen_at) as owner_is_online,
               p.last_seen_at as owner_last_seen_at
        from public.apps a join public.profiles p on p.id = a.owner_id
        where a.status = 'recruiting' and a.owner_id <> v_uid
          and not public.fn_is_blocked(v_uid, a.owner_id)
          and not exists (select 1 from public.app_testers e
                          where e.app_id = a.id and e.tester_id = v_uid and e.status in ('joined', 'completed'))
        order by public.fn_is_online(p.last_seen_at) desc,
                 exists (select 1 from public.check_ins c where c.tester_id = a.owner_id and c.day = v_today) desc,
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
             public.fn_spots_left(a.id) as spots_left,
             (public.fn_spots_left(a.id) > 0) as has_spots,
             (select count(*) from public.app_testers e
               where e.app_id = a.id and e.status in ('joined', 'completed'))::int as opted_in,
             p.display_name as owner_name, p.avatar_url as owner_avatar, p.karma as owner_karma,
             exists (select 1 from public.check_ins c where c.tester_id = a.owner_id and c.day = v_today) as owner_active_today,
             public.fn_is_online(p.last_seen_at) as owner_is_online,
             p.last_seen_at as owner_last_seen_at,
             (select e.status from public.app_testers e
               where e.app_id = a.id and e.tester_id = v_uid) as my_status
      from public.apps a join public.profiles p on p.id = a.owner_id
      where a.status in ('recruiting', 'testing') and a.owner_id <> v_uid
        and not public.fn_is_blocked(v_uid, a.owner_id)
        and (v_cat is null or a.category = v_cat)
        and (v_q is null or a.name ilike '%' || v_q || '%' or a.description ilike '%' || v_q || '%' or p.display_name ilike '%' || v_q || '%')
      order by (public.fn_spots_left(a.id) > 0) desc,
               public.fn_is_online(p.last_seen_at) desc,
               exists (select 1 from public.check_ins c where c.tester_id = a.owner_id and c.day = v_today) desc,
               p.karma desc, a.listed_at desc nulls last
      limit least(greatest(coalesce(p_limit, 20), 1), 50) offset greatest(coalesce(p_offset, 0), 0)
    ) t);
end;
$$;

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
    'tester_faces', (
      select coalesce(jsonb_agg(jsonb_build_object('id', p.id, 'display_name', p.display_name, 'avatar_url', p.avatar_url)), '[]'::jsonb)
      from (select e.tester_id from public.app_testers e
            where e.app_id = p_app_id and e.status in ('joined', 'completed') order by e.joined_at limit 12) f
      join public.profiles p on p.id = f.tester_id
      where p.is_public and not public.fn_is_blocked(v_uid, p.id))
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
    where r.tester_id = p_user_id and a.owner_id = v_uid)
   or exists (
    select 1 from public.swap_requests s
    where (s.requester_id = v_uid and s.target_id = p_user_id)
       or (s.target_id = v_uid and s.requester_id = p_user_id));

  if p_user_id <> v_uid and not v_p.is_public and not v_is_my_tester then
    perform public.fn_raise('forbidden');
  end if;

  return jsonb_build_object(
    'profile', jsonb_build_object(
      'id', v_p.id, 'username', v_p.username, 'display_name', v_p.display_name,
      'bio', v_p.bio, 'avatar_url', v_p.avatar_url, 'karma', v_p.karma,
      'is_online', public.fn_is_online(v_p.last_seen_at),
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
        'app_id', a.id, 'name', a.name, 'icon_url', a.icon_url, 'status', e.status,
        'joined_at', e.joined_at,
        'days_done', (select count(*) from public.check_ins c where c.enrollment_id = e.id)
      ) order by e.joined_at desc), '[]'::jsonb)
      from public.app_testers e join public.apps a on a.id = e.app_id
      where e.tester_id = p_user_id and a.owner_id = v_uid)
  );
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
        p.last_seen_at,
        public.fn_is_online(p.last_seen_at) as is_online,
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

-- ------------------------------------------------------------ 9. Function permissions
revoke execute on function public.fn_is_online(timestamptz) from public, anon;
grant execute on function public.fn_is_online(timestamptz) to authenticated;

revoke execute on function public.fn_sync_swap_completions(uuid) from public, anon, authenticated;
revoke execute on function public.fn_enroll_for_swap(uuid, uuid) from public, anon, authenticated;

revoke execute on function public.rpc_ping_presence() from public, anon;
grant execute on function public.rpc_ping_presence() to authenticated;

revoke execute on function public.rpc_get_swap_hub(text) from public, anon;
grant execute on function public.rpc_get_swap_hub(text) to authenticated;

revoke execute on function public.rpc_request_swap(uuid, uuid, text) from public, anon;
grant execute on function public.rpc_request_swap(uuid, uuid, text) to authenticated;

revoke execute on function public.rpc_respond_swap(uuid, text) from public, anon;
grant execute on function public.rpc_respond_swap(uuid, text) to authenticated;
