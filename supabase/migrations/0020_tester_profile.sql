-- 0020_tester_profile.sql
-- A developer can open the profile of a tester who joined (or asked to rejoin) one of their apps,
-- even when that tester's profile is private. Only basic info is returned. Safe to run twice.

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
    where r.tester_id = p_user_id and a.owner_id = v_uid);

  if p_user_id <> v_uid and not v_p.is_public and not v_is_my_tester then
    perform public.fn_raise('forbidden');
  end if;

  return jsonb_build_object(
    'profile', jsonb_build_object('id', v_p.id, 'username', v_p.username, 'display_name', v_p.display_name,
                                  'bio', v_p.bio, 'avatar_url', v_p.avatar_url, 'karma', v_p.karma,
                                  'created_at', v_p.created_at),
    'stats', jsonb_build_object(
        'apps_tested', (select count(*) from public.app_testers e where e.tester_id = p_user_id and e.status = 'completed'),
        'best_streak', (select coalesce(max(public.fn_current_streak(e.id)), 0) from public.app_testers e
                        where e.tester_id = p_user_id and e.status = 'joined'),
        'karma', v_p.karma),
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

revoke execute on function public.rpc_get_tester_profile(uuid) from public, anon;
grant execute on function public.rpc_get_tester_profile(uuid) to authenticated;
