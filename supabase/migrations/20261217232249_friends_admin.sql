create table friends_private.usage_daily (
    day date not null,
    operation text not null,
    calls bigint not null,
    response_bytes bigint not null,
    primary key (day, operation)
);

create table friends_private.client_policy (
    singleton boolean primary key default true check (singleton),
    mode text not null check (mode in ('live', 'balanced', 'saver'))
);
insert into friends_private.client_policy values (true, 'live');

alter table friends_private.usage_daily enable row level security;
alter table friends_private.client_policy enable row level security;
revoke all on friends_private.usage_daily, friends_private.client_policy from public, anon, authenticated;

create function friends_private.monitored_action(action text, payload jsonb)
returns jsonb
language plpgsql security definer set search_path = ''
as $$
declare
    answer jsonb;
    current_mode text;
begin
    answer := friends_private.run_action(action, payload);
    if action in ('overview', 'presence') then
        select mode into current_mode from friends_private.client_policy where singleton;
        answer := answer || jsonb_build_object('policy', current_mode);
    end if;
    insert into friends_private.usage_daily as usage (day, operation, calls, response_bytes)
    values (timezone('UTC', now())::date, action, 1, coalesce(octet_length(answer::text), 4))
    on conflict (day, operation) do update
        set calls = usage.calls + 1, response_bytes = usage.response_bytes + excluded.response_bytes;
    return answer;
end
$$;

create or replace function public.friends_action(action text, payload jsonb default '{}'::jsonb)
returns jsonb
language sql security invoker set search_path = ''
as $$
    select friends_private.monitored_action(action, payload)
$$;

revoke execute on function friends_private.monitored_action(text, jsonb) from public, anon, authenticated;
grant execute on function friends_private.monitored_action(text, jsonb) to authenticated;
revoke execute on function friends_private.run_action(text, jsonb) from authenticated;

create function friends_private.admin_snapshot()
returns jsonb
language sql stable set search_path = ''
as $$
    select jsonb_build_object(
        'database_bytes', pg_database_size(current_database()),
        'registered', (select count(*) from friends_private.profiles),
        'online', (select count(distinct user_id) from friends_private.presence where seen_at > now() - interval '60 seconds'),
        'pending', (select count(*) from friends_private.relationships where not accepted),
        'friendships', (select count(*) from friends_private.relationships where accepted),
        'wrapped_shared', (select count(*) from friends_private.profiles where wrapped is not null),
        'mode', (select mode from friends_private.client_policy where singleton),
        'profiles', coalesce((
            select jsonb_agg(row_data order by row_data->>'registered_at' desc)
            from (
                select jsonb_build_object(
                    'id', profile.friend_id, 'name', profile.display_name,
                    'registered_at', account.created_at,
                    'online', exists (
                        select 1 from friends_private.presence
                        where user_id = profile.user_id and seen_at > now() - interval '60 seconds'
                    )
                ) as row_data
                from friends_private.profiles profile join auth.users account on account.id = profile.user_id
                order by account.created_at desc nulls last
                limit 30
            ) latest
        ), '[]'::jsonb),
        'usage', coalesce((
            select jsonb_agg(jsonb_build_object(
                'day', day, 'operation', operation, 'calls', calls, 'bytes', response_bytes
            ) order by day, operation)
            from friends_private.usage_daily where day >= timezone('UTC', now())::date - 29
        ), '[]'::jsonb)
    )
$$;

revoke execute on function friends_private.admin_snapshot() from public, anon, authenticated;

