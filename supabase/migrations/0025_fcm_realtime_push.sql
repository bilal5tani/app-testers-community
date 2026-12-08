-- 0025_fcm_realtime_push.sql
-- Real-time FCM push notifications for:
--   1) New apps posted for testing (new_apps enabled by default + draft->recruiting handling)
--   2) 14-day test sessions nearing completion (1-2 days left, from check-in, nightly rollover, and reminders)
-- Safe to run multiple times.

-- ------------------------------------------------------------ 1. Notification preference defaults & column
alter table public.notification_prefs
  add column if not exists session_nearing_complete boolean not null default true;

alter table public.notification_prefs
  alter column new_apps set default true;

-- Enable new_apps for existing users who haven't customized their notification preferences yet
update public.notification_prefs
   set new_apps = true
 where new_apps = false
   and updated_at = created_at;

-- ------------------------------------------------------------ 2. Allow saving session_nearing_complete in rpc_save_prefs
create or replace function public.rpc_save_prefs(p_prefs jsonb)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_key text;
  v_row public.notification_prefs;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  if p_prefs is null or jsonb_typeof(p_prefs) <> 'object' then perform public.fn_raise('invalid_input', 'prefs'); end if;
  for v_key in select jsonb_object_keys(p_prefs) loop
    if v_key not in ('remind', 'streak_risk', 'new_apps', 'session_nearing_complete',
                     'tester_joined', 'tester_missed', 'reached_target', 'period_complete',
                     'weekly', 'remind_at') then
      perform public.fn_raise('invalid_input', v_key);
    end if;
  end loop;
  begin
    update public.notification_prefs p set
      remind                   = case when p_prefs ? 'remind'                   then (p_prefs ->> 'remind')::boolean else p.remind end,
      streak_risk              = case when p_prefs ? 'streak_risk'              then (p_prefs ->> 'streak_risk')::boolean else p.streak_risk end,
      new_apps                 = case when p_prefs ? 'new_apps'                 then (p_prefs ->> 'new_apps')::boolean else p.new_apps end,
      session_nearing_complete = case when p_prefs ? 'session_nearing_complete' then (p_prefs ->> 'session_nearing_complete')::boolean else p.session_nearing_complete end,
      tester_joined            = case when p_prefs ? 'tester_joined'            then (p_prefs ->> 'tester_joined')::boolean else p.tester_joined end,
      tester_missed            = case when p_prefs ? 'tester_missed'            then (p_prefs ->> 'tester_missed')::boolean else p.tester_missed end,
      reached_target           = case when p_prefs ? 'reached_target'           then (p_prefs ->> 'reached_target')::boolean else p.reached_target end,
      period_complete          = case when p_prefs ? 'period_complete'          then (p_prefs ->> 'period_complete')::boolean else p.period_complete end,
      weekly                   = case when p_prefs ? 'weekly'                   then (p_prefs ->> 'weekly')::boolean else p.weekly end,
      remind_at                = case when p_prefs ? 'remind_at'                then (p_prefs ->> 'remind_at')::time else p.remind_at end
    where p.user_id = v_uid
    returning * into v_row;
  exception when invalid_text_representation or datetime_field_overflow or invalid_datetime_format then
    perform public.fn_raise('invalid_input', 'bad_value');
  end;
  return to_jsonb(v_row) - 'created_at' - 'updated_at';
end;
$$;

-- ------------------------------------------------------------ 3. Real-time push when a new app is posted for testing
create or replace function public.trg_fn_apps_listed()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  -- Notify when newly listed or when transitioning out of draft into recruiting
  if tg_op = 'UPDATE' and coalesce(old.status::text, '') <> 'draft' then
    return new;
  end if;

  insert into public.notifications (user_id, type, title, body, data)
  select np.user_id,
         'new_apps',
         'New app needs testers',
         new.name || ' needs ' || new.testers_needed || ' testers (' || new.category || '). Tap to join!',
         jsonb_build_object(
           'route', 'app/' || new.id,
           'app_id', new.id,
           'category', new.category,
           'testers_needed', new.testers_needed
         )
  from public.notification_prefs np
  where np.new_apps
    and np.user_id <> new.owner_id
    and not public.fn_is_blocked(np.user_id, new.owner_id);

  return new;
end;
$$;

drop trigger if exists trg_apps_listed on public.apps;
create trigger trg_apps_listed
  after insert or update of status on public.apps
  for each row
  when (new.status = 'recruiting')
  execute function public.trg_fn_apps_listed();

-- ------------------------------------------------------------ 4. Real-time push on check-in when tester's 14-day test nears completion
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

  return jsonb_build_object(
    'day',        v_today,
    'already',    v_inserted = 0,
    'streak',     public.fn_current_streak(v_enr.id),
    'days_done',  v_days_done
  );
end;
$$;

-- ------------------------------------------------------------ 5. Nightly rollover: nearing completion alerts (Day 12 / Day 13) + completion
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
begin
  select nullif(c.value, '')::date into v_last from public.app_config c where c.key = 'last_rollover_day';
  if v_last is not null and v_last >= v_day then
    return jsonb_build_object('skipped', true, 'last_rollover_day', v_last);
  end if;

  -- 1. snapshot, qualified days, nearing-completion & completion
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

  -- 2. misses and auto-drop (only testers who joined before that day, only apps still open)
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

  -- 3. apps that lost testers reopen for recruiting
  update public.apps a set status = 'recruiting'
   where a.status = 'testing'
     and (select count(*) from public.app_testers e where e.app_id = a.id and e.status in ('joined', 'completed')) < a.testers_needed;

  insert into public.app_config (key, value) values ('last_rollover_day', v_day::text)
  on conflict (key) do update set value = excluded.value;

  return jsonb_build_object('day', v_day, 'completed', v_completed, 'dropped', v_dropped);
end;
$$;

-- ------------------------------------------------------------ 6. Remind testers whose 14-day test is nearing completion today
create or replace function public.fn_create_reminders(p_now timestamptz default now())
returns int
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_tz text := (select c.value from public.app_config c where c.key = 'timezone');
  v_today date := public.fn_today();
  v_required int := public.fn_config_int('required_days');
  v_local time := (p_now at time zone v_tz)::time;
  v_count int := 0;
  v_n int;
begin
  -- testers whose 14-day session has 1-2 days remaining and who have not checked in today
  insert into public.notifications (user_id, type, title, body, data)
  select np.user_id,
         'session_nearing_complete',
         case when x.days_left = 1 then 'Final day! Check in today' else 'Almost done — check in today' end,
         x.name || ' only has ' || x.days_left || case when x.days_left = 1 then ' day' else ' days' end ||
           ' left in the ' || v_required || '-day test.',
         jsonb_build_object('route', 'app/' || x.app_id, 'app_id', x.app_id, 'days_left', x.days_left)
  from public.notification_prefs np
  join lateral (
    select a.id as app_id,
           a.name,
           (v_required - greatest(a.qualified_days, (select count(*)::int from public.check_ins c where c.enrollment_id = e.id))) as days_left
    from public.app_testers e
    join public.apps a on a.id = e.app_id
    where e.tester_id = np.user_id
      and e.status = 'joined'
      and a.status in ('recruiting', 'testing')
      and (e.joined_at at time zone v_tz)::date <= v_today
      and not exists (select 1 from public.check_ins c where c.enrollment_id = e.id and c.day = v_today)
      and (v_required - greatest(a.qualified_days, (select count(*)::int from public.check_ins c where c.enrollment_id = e.id))) between 1 and 2
    order by days_left asc
    limit 1
  ) x on true
  where np.session_nearing_complete
    and ((extract(epoch from (v_local - np.remind_at)) / 60)::int + 1440) % 1440 < 15
    and not exists (
      select 1 from public.notifications n
      where n.user_id = np.user_id
        and n.type = 'session_nearing_complete'
        and (n.created_at at time zone v_tz)::date = v_today
    );
  get diagnostics v_n = row_count; v_count := v_count + v_n;

  -- testers who have not checked in today
  insert into public.notifications (user_id, type, title, body, data)
  select np.user_id, 'remind', 'Time to check in',
         'You have ' || x.pending || ' test' || case when x.pending > 1 then 's' else '' end || ' to check in today.',
         jsonb_build_object('route', 'home')
  from public.notification_prefs np
  join lateral (
    select count(*) as pending from public.app_testers e
    where e.tester_id = np.user_id and e.status = 'joined'
      and (e.joined_at at time zone v_tz)::date <= v_today
      and not exists (select 1 from public.check_ins c where c.enrollment_id = e.id and c.day = v_today)) x on x.pending > 0
  where np.remind
    and ((extract(epoch from (v_local - np.remind_at)) / 60)::int + 1440) % 1440 < 15
    and not exists (select 1 from public.notifications n where n.user_id = np.user_id and n.type = 'remind'
                    and (n.created_at at time zone v_tz)::date = v_today);
  get diagnostics v_n = row_count; v_count := v_count + v_n;

  -- streak at risk: checked in yesterday, not yet today
  insert into public.notifications (user_id, type, title, body, data)
  select np.user_id, 'streak_risk', 'Your streak is at risk',
         'Check in today to keep your streak on ' || x.name || '.',
         jsonb_build_object('route', 'app/' || x.app_id, 'app_id', x.app_id)
  from public.notification_prefs np
  join lateral (
    select a.id as app_id, a.name from public.app_testers e join public.apps a on a.id = e.app_id
    where e.tester_id = np.user_id and e.status = 'joined'
      and exists (select 1 from public.check_ins c where c.enrollment_id = e.id and c.day = v_today - 1)
      and not exists (select 1 from public.check_ins c where c.enrollment_id = e.id and c.day = v_today)
    order by public.fn_current_streak(e.id) desc limit 1) x on true
  where np.streak_risk
    and ((extract(epoch from (v_local - np.remind_at)) / 60)::int + 1440) % 1440 < 15
    and not exists (select 1 from public.notifications n where n.user_id = np.user_id and n.type = 'streak_risk'
                    and (n.created_at at time zone v_tz)::date = v_today);
  get diagnostics v_n = row_count; v_count := v_count + v_n;

  -- developers: testers still missing today
  insert into public.notifications (user_id, type, title, body, data)
  select np.user_id, 'tester_missed', 'Testers still to check in',
         x.missing || ' of your testers have not checked in today.',
         jsonb_build_object('route', 'progress')
  from public.notification_prefs np
  join lateral (
    select count(*) as missing from public.app_testers e join public.apps a on a.id = e.app_id
    where a.owner_id = np.user_id and e.status = 'joined' and a.status in ('recruiting', 'testing')
      and (e.joined_at at time zone v_tz)::date < v_today
      and not exists (select 1 from public.check_ins c where c.enrollment_id = e.id and c.day = v_today)) x on x.missing > 0
  where np.tester_missed
    and ((extract(epoch from (v_local - np.remind_at)) / 60)::int + 1440) % 1440 < 15
    and not exists (select 1 from public.notifications n where n.user_id = np.user_id and n.type = 'tester_missed'
                    and n.data ->> 'route' = 'progress' and (n.created_at at time zone v_tz)::date = v_today);
  get diagnostics v_n = row_count; v_count := v_count + v_n;

  return v_count;
end;
$$;

revoke execute on function public.fn_daily_rollover(date) from public, anon, authenticated;
revoke execute on function public.fn_create_reminders(timestamptz) from public, anon, authenticated;
grant execute on function public.rpc_save_prefs(jsonb) to authenticated;
grant execute on function public.rpc_check_in(uuid, text) to authenticated;
