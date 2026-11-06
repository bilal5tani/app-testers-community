-- 0021_unblock.sql
-- Blocked users list and unblock. Safe to run twice.

create or replace function public.rpc_list_blocks()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare v_uid uuid := (select auth.uid());
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  return (
    select coalesce(jsonb_agg(jsonb_build_object(
      'user_id', p.id, 'display_name', p.display_name, 'username', p.username,
      'avatar_url', p.avatar_url) order by p.display_name), '[]'::jsonb)
    from public.blocks b join public.profiles p on p.id = b.blocked_id
    where b.blocker_id = v_uid);
end;
$$;

create or replace function public.rpc_unblock_user(p_user_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare v_uid uuid := (select auth.uid());
begin
  if v_uid is null then perform public.fn_raise('not_authenticated'); end if;
  delete from public.blocks where blocker_id = v_uid and blocked_id = p_user_id;
  return jsonb_build_object('ok', true);
end;
$$;

revoke execute on function public.rpc_list_blocks()          from public, anon;
revoke execute on function public.rpc_unblock_user(uuid)     from public, anon;
grant execute on function public.rpc_list_blocks()           to authenticated;
grant execute on function public.rpc_unblock_user(uuid)      to authenticated;
