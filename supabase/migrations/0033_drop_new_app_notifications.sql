-- 0033_drop_new_app_notifications.sql
-- Stop generating notification rows when a new app is listed;
-- replaced by a local "new" dot indicator on Discover.
-- Safe to run multiple times; does not modify any other triggers or functions.

drop trigger if exists trg_apps_listed on public.apps;
drop function if exists public.trg_fn_apps_listed();
