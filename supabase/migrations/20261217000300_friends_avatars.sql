alter table friends_private.profiles
    add column avatar_jpeg text,
    add column avatar_revision uuid,
    add constraint friends_avatar_size check (char_length(avatar_jpeg) <= 32768);

create or replace function friends_private.profile_view(
    profile friends_private.profiles,
    include_activity boolean
) returns jsonb
language sql stable set search_path = ''
as $$
    select jsonb_build_object(
        'id', profile.friend_id,
        'name', profile.display_name,
        'wrappedVisible', include_activity and profile.wrapped is not null,
        'avatarRevision', case when include_activity then profile.avatar_revision end,
        'online', presence.seen_at is not null,
        'track', presence.track
    )
    from (values (1)) anchor(value)
    left join lateral (
        select seen_at, track
        from friends_private.presence
        where include_activity and user_id = profile.user_id and seen_at > now() - interval '60 seconds'
        order by (track is not null) desc, seen_at desc
        limit 1
    ) presence on true
$$;

create function friends_private.avatar_action(action text, payload jsonb)
returns jsonb
language plpgsql set search_path = ''
as $$
declare
    actor uuid := auth.uid();
    actor_profile friends_private.profiles;
    target friends_private.profiles;
    picture text;
begin
    if actor is null then
        raise exception using errcode = '42501', message = 'authentication_required';
    end if;
    select * into actor_profile from friends_private.profiles where user_id = actor;
    if not found then
        raise exception using errcode = 'P0001', message = 'profile_required';
    end if;

    if action = 'save_avatar' then
        perform friends_private.take_rate(actor, 'save_avatar', 8);
        if not (payload ? 'image') or jsonb_typeof(payload->'image') not in ('null', 'string') then
            raise exception using errcode = 'P0001', message = 'invalid_avatar';
        end if;
        picture := payload->>'image';
        if picture is not null and (
            char_length(picture) not between 48 and 32768
            or picture !~ '^/9j/[a-zA-Z0-9+/]*={0,2}$'
            or mod(char_length(picture), 4) <> 0
        ) then
            raise exception using errcode = 'P0001', message = 'invalid_avatar';
        end if;
        update friends_private.profiles
        set avatar_jpeg = picture, avatar_revision = case when picture is not null then gen_random_uuid() end
        where user_id = actor
        returning * into actor_profile;
        return friends_private.profile_view(actor_profile, true);
    end if;

    select * into target from friends_private.profiles where friend_id = payload->>'id';
    if not found or target.avatar_revision is null
       or target.avatar_revision::text is distinct from payload->>'revision'
       or (target.user_id <> actor and not exists (
            select 1 from friends_private.relationships
            where lower_user = least(actor, target.user_id)
              and upper_user = greatest(actor, target.user_id) and accepted
       )) then
        return null;
    end if;
    return to_jsonb(target.avatar_jpeg);
end
$$;

revoke execute on function friends_private.avatar_action(text, jsonb) from public, anon, authenticated;

create or replace function friends_private.monitored_action(action text, payload jsonb)
returns jsonb
language plpgsql security definer set search_path = ''
as $$
declare
    answer jsonb;
    current_mode text;
begin
    if action in ('avatar', 'save_avatar') then
        answer := friends_private.avatar_action(action, payload);
    else
        answer := friends_private.run_action(action, payload);
    end if;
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

