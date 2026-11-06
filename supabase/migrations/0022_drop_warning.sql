-- 0022_drop_warning.sql
-- Warn the developer and the tester one missed day BEFORE auto-drop. Same rollover as 0016, plus the warning.
-- Safe to run twice. Needs auto_drop_after_missed >= 2 in app_config.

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
  v_completed int := 0;
  v_dropped int := 0;
begin
  select nullif(c.value, '')::date into v_last from public.app_config c where c.key = 'last_rollover_day';
  if v_last is not null and v_last >= v_day then
    return jsonb_build_object('skipped', true, 'last_rollover_day', v_last);
  end if;

  -- 1. snapshot, qualified days, completion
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
      update public.apps set qualified_days = least(r.qualified_days + 1, v_required) where id = r.id;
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

  -- 3. apps that lost testers reopen for recruiting
  update public.apps a set status = 'recruiting'
   where a.status = 'testing'
     and (select count(*) from public.app_testers e where e.app_id = a.id and e.status in ('joined', 'completed')) < a.testers_needed;

  insert into public.app_config (key, value) values ('last_rollover_day', v_day::text)
  on conflict (key) do update set value = excluded.value;

  return jsonb_build_object('day', v_day, 'completed', v_completed, 'dropped', v_dropped);
end;
$$;
