-- 0027_community_group.sql
-- Shared Community Google Group support:
--   1. Stores community_group_name, community_group_url, and community_group_email in app_config
--   2. Tracks whether each user joined the shared community Google Group on profiles
--   3. Tracks uses_community_group on apps and resolves the shared URL automatically
--   4. Adds rpc_get_community_config() and rpc_set_community_group_joined()
-- Safe to run multiple times.

insert into public.app_config (key, value) values
  ('community_group_name',  'App Testers Community Group'),
  ('community_group_url',   'https://groups.google.com/g/app-testers-community'),
  ('community_group_email', 'app-testers-community@googlegroups.com')
on conflict (key) do nothing;

alter table public.profiles
  add column if not exists joined_community_group_at timestamptz;

alter table public.apps
  add column if not exists uses_community_group boolean not null default false;

update public.apps a
   set uses_community_group = true
 where btrim(a.group_url) = (
   select btrim(c.value) from public.app_config c where c.key = 'community_group_url'
 )
   and not a.uses_community_group;

create or replace function public.fn_config_text(p_key text, p_fallback text default null)
returns text
language sql
stable
security definer
set search_path = ''
as $$
  select coalesce(
    (select nullif(btrim(c.value), '') from public.app_config c where c.key = p_key),
    p_fallback
  );
$$;

create or replace function public.rpc_get_community_config()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_joined boolean := false;
begin
  if v_uid is not null then
    select (p.joined_community_group_at is not null)
      into v_joined
      from public.profiles p
     where p.id = v_uid;
  end if;

  return jsonb_build_object(
    'group_name',  public.fn_config_text('community_group_name',  'App Testers Community Group'),
    'group_url',   public.fn_config_text('community_group_url',   'https://groups.google.com/g/app-testers-community'),
    'group_email', public.fn_config_text('community_group_email', 'app-testers-community@googlegroups.com'),
    'joined_community_group', coalesce(v_joined, false)
  );
end;
$$;

create or replace function public.rpc_set_community_group_joined(p_joined boolean default true)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  update public.profiles p
     set joined_community_group_at = case
       when coalesce(p_joined, true) then coalesce(p.joined_community_group_at, now())
       else null
     end
   where p.id = v_uid;

  return public.rpc_get_community_config();
end;
$$;

-- Drop old 8-arg signature if present so PostgREST sees one unambiguous rpc_create_app
drop function if exists public.rpc_create_app(
  text, text, public.app_category, text, text, text, text, int
);

create or replace function public.rpc_create_app(
  p_name                 text,
  p_package_name         text,
  p_category             public.app_category,
  p_description          text,
  p_icon_url             text,
  p_opt_in_url           text,
  p_group_url            text,
  p_testers_needed       int default 12,
  p_uses_community_group boolean default false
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
  v_use_common boolean := coalesce(p_uses_community_group, false);
  v_common_url text := public.fn_config_text('community_group_url', 'https://groups.google.com/g/app-testers-community');
  v_final_group text;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;

  select count(*) into v_active_tests from public.app_testers e
  where e.tester_id = v_uid and e.status in ('joined', 'completed');

  select coalesce(p.karma, 0) into v_karma from public.profiles p where p.id = v_uid;

  if v_active_tests < 1 and v_karma < 1 then
    perform public.fn_raise('test_first_required');
  end if;

  v_final_group := case
    when v_use_common then v_common_url
    else btrim(p_group_url)
  end;

  if btrim(v_final_group) = btrim(v_common_url) then
    v_use_common := true;
  end if;

  begin
    insert into public.apps (owner_id, name, package_name, category, description, icon_url,
                             opt_in_url, group_url, uses_community_group, testers_needed, status, listed_at)
    values (v_uid, btrim(p_name), btrim(p_package_name), coalesce(p_category, 'tools'),
            nullif(btrim(p_description), ''), nullif(btrim(p_icon_url), ''),
            btrim(p_opt_in_url), v_final_group, v_use_common, coalesce(p_testers_needed, 12),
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

create or replace function public.rpc_update_app(p_app_id uuid, p_fields jsonb)
returns public.apps
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_app public.apps;
  v_taken int;
  v_needed int;
  v_status public.app_status;
  v_constraint text;
  v_key text;
  v_use_common boolean;
  v_common_url text := public.fn_config_text('community_group_url', 'https://groups.google.com/g/app-testers-community');
  v_group_url text;
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  if p_fields is null or jsonb_typeof(p_fields) <> 'object' then
    perform public.fn_raise('invalid_input', 'fields');
  end if;

  for v_key in select jsonb_object_keys(p_fields) loop
    if v_key not in ('name', 'category', 'description', 'icon_url', 'opt_in_url',
                     'group_url', 'uses_community_group', 'testers_needed', 'status') then
      perform public.fn_raise('invalid_input', v_key);
    end if;
  end loop;

  select * into v_app from public.apps where id = p_app_id for update;
  if not found then perform public.fn_raise('not_found'); end if;
  if v_app.owner_id <> v_uid then perform public.fn_raise('forbidden'); end if;
  if v_app.status in ('draft', 'completed') then perform public.fn_raise('app_not_open'); end if;

  select count(*) into v_taken from public.app_testers e
  where e.app_id = p_app_id and e.status in ('joined', 'completed');

  v_needed := case when p_fields ? 'testers_needed' then (p_fields ->> 'testers_needed')::int
                   else v_app.testers_needed end;
  if v_needed < v_taken then perform public.fn_raise('invalid_input', 'testers_needed_below_joined'); end if;

  v_status := v_app.status;
  if p_fields ? 'status' then
    case p_fields ->> 'status'
      when 'paused' then v_status := 'paused';
      when 'active' then
        if v_app.status <> 'paused' then perform public.fn_raise('invalid_input', 'status'); end if;
        v_status := 'recruiting';
      else perform public.fn_raise('invalid_input', 'status');
    end case;
  end if;
  if v_status in ('recruiting', 'testing') then
    v_status := case when v_taken >= v_needed then 'testing' else 'recruiting' end;
  end if;

  v_use_common := case
    when p_fields ? 'uses_community_group' then coalesce((p_fields ->> 'uses_community_group')::boolean, false)
    when p_fields ? 'group_url' then (btrim(p_fields ->> 'group_url') = btrim(v_common_url))
    else v_app.uses_community_group
  end;

  v_group_url := case
    when v_use_common then v_common_url
    when p_fields ? 'group_url' then btrim(p_fields ->> 'group_url')
    else v_app.group_url
  end;

  begin
    update public.apps a set
      name                 = case when p_fields ? 'name'        then btrim(p_fields ->> 'name') else a.name end,
      category             = case when p_fields ? 'category'    then (p_fields ->> 'category')::public.app_category else a.category end,
      description          = case when p_fields ? 'description' then nullif(btrim(p_fields ->> 'description'), '') else a.description end,
      icon_url             = case when p_fields ? 'icon_url'    then nullif(btrim(p_fields ->> 'icon_url'), '') else a.icon_url end,
      opt_in_url           = case when p_fields ? 'opt_in_url'  then btrim(p_fields ->> 'opt_in_url') else a.opt_in_url end,
      group_url            = v_group_url,
      uses_community_group = v_use_common,
      testers_needed       = v_needed,
      status               = v_status
    where a.id = p_app_id
    returning * into v_app;
  exception
    when check_violation or unique_violation or not_null_violation then
      get stacked diagnostics v_constraint = constraint_name;
      perform public.fn_raise('invalid_input', v_constraint);
    when invalid_text_representation then
      perform public.fn_raise('invalid_input', 'bad_value');
  end;

  return v_app;
end;
$$;

grant execute on function public.fn_config_text(text, text) to anon, authenticated;
grant execute on function public.rpc_get_community_config() to anon, authenticated;
grant execute on function public.rpc_set_community_group_joined(boolean) to authenticated;
grant execute on function public.rpc_create_app(text, text, public.app_category, text, text, text, text, int, boolean) to authenticated;
grant execute on function public.rpc_update_app(uuid, jsonb) to authenticated;
