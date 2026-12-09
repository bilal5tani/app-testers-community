-- 0028_uninstall_detection.sql
-- Two-way install/uninstall tracking:
--   1. Clears verified_at/version metadata or preserves history cleanly when install_state flips to 'Not Installed'
--   2. Automatically alerts the app owner via notifications (+ FCM push) if an active tester uninstalls the app
--      after previously having it installed.
-- Safe to run multiple times.

create or replace function public.trg_fn_tester_status_uninstalled_alert()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_app public.apps;
  v_tester_name text;
begin
  if old.install_state = 'Installed' and new.install_state = 'Not Installed' then
    select * into v_app from public.apps where id = new.app_id;
    if not found or v_app.status not in ('recruiting', 'testing') then
      return new;
    end if;

    -- Only notify if this tester is still actively enrolled
    if not exists (
      select 1 from public.app_testers e
      where e.app_id = new.app_id
        and e.tester_id = new.tester_id
        and e.status = 'joined'
    ) then
      return new;
    end if;

    -- Avoid duplicate alerts within 6 hours for the same tester & app
    if exists (
      select 1 from public.notifications n
      where n.user_id = v_app.owner_id
        and n.type = 'tester_missed'
        and n.data ->> 'app_id' = new.app_id::text
        and n.data ->> 'tester_id' = new.tester_id::text
        and n.data ->> 'event' = 'uninstalled'
        and n.created_at > now() - interval '6 hours'
    ) then
      return new;
    end if;

    select coalesce(nullif(btrim(p.display_name), ''), 'A tester')
      into v_tester_name
      from public.profiles p
     where p.id = new.tester_id;

    perform public.fn_notify(
      v_app.owner_id,
      'tester_missed',
      'Tester uninstalled your app',
      v_tester_name || ' uninstalled ' || v_app.name || '. They must keep it installed for the 14-day test.',
      jsonb_build_object(
        'route', 'app/' || new.app_id || '/progress',
        'app_id', new.app_id,
        'tester_id', new.tester_id,
        'event', 'uninstalled'
      )
    );
  end if;

  return new;
end;
$$;

drop trigger if exists trg_tester_status_uninstalled_alert on public.tester_status;
create trigger trg_tester_status_uninstalled_alert
  after update of install_state on public.tester_status
  for each row
  execute function public.trg_fn_tester_status_uninstalled_alert();
