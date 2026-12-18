alter table friends_private.profiles
    add column live_track_visible boolean not null default true,
    add column private_wrapped jsonb;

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
        'wrappedSaved', profile.user_id = auth.uid() and (profile.wrapped is not null or profile.private_wrapped is not null),
        'liveTrackVisible', case when profile.user_id = auth.uid() then profile.live_track_visible end,
        'avatarRevision', case when include_activity then profile.avatar_revision end,
        'online', presence.seen_at is not null,
        'track', case when profile.live_track_visible then presence.track end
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

create function friends_private.save_privacy(payload jsonb)
returns jsonb
language plpgsql set search_path = ''
as $$
declare
    actor uuid := auth.uid();
    updated friends_private.profiles;
begin
    if actor is null then
        raise exception using errcode = '42501', message = 'authentication_required';
    end if;
    if jsonb_typeof(payload) is distinct from 'object'
       or not (payload ?| array['wrappedVisible', 'liveTrackVisible'])
       or (payload ? 'wrappedVisible' and jsonb_typeof(payload->'wrappedVisible') is distinct from 'boolean')
       or (payload ? 'liveTrackVisible' and jsonb_typeof(payload->'liveTrackVisible') is distinct from 'boolean') then
        raise exception using errcode = 'P0001', message = 'invalid_input';
    end if;
    perform friends_private.take_rate(actor, 'save_privacy', 30);
    update friends_private.profiles
    set live_track_visible = coalesce((payload->>'liveTrackVisible')::boolean, live_track_visible),
        wrapped = case (payload->>'wrappedVisible')::boolean
            when true then coalesce(wrapped, private_wrapped)
            when false then null
            else wrapped
        end,
        private_wrapped = case (payload->>'wrappedVisible')::boolean
            when true then null
            when false then coalesce(wrapped, private_wrapped)
            else private_wrapped
        end
    where user_id = actor
    returning * into updated;
    if not found then
        raise exception using errcode = 'P0001', message = 'profile_required';
    end if;
    if payload->'liveTrackVisible' = 'false'::jsonb then
        update friends_private.presence set track = null where user_id = actor and track is not null;
    end if;
    return friends_private.profile_view(updated, true);
end
$$;

revoke execute on function friends_private.save_privacy(jsonb) from public, anon, authenticated;

create or replace function friends_private.monitored_action(action text, payload jsonb)
returns jsonb
language plpgsql security definer set search_path = ''
as $$
declare
    answer jsonb;
    current_mode text;
    live_track_visible boolean;
begin
    if action in ('avatar', 'save_avatar') then
        answer := friends_private.avatar_action(action, payload);
    elsif action in ('playlists_settings', 'playlists_visibility', 'playlist_publish', 'playlist_unpublish', 'friend_playlists', 'friend_playlist') then
        answer := friends_private.playlist_action(action, payload);
    elsif action = 'save_privacy' then
        answer := friends_private.save_privacy(payload);
    else
        if action = 'presence' then
            -- Serialize heartbeats with privacy changes, including requests from older APKs.
            select profile.live_track_visible into live_track_visible from friends_private.profiles profile
            where profile.user_id = auth.uid() for share;
            if live_track_visible is false then
                payload := payload - 'track';
            end if;
        end if;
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
