create schema friends_private;

create table friends_private.profiles (
    user_id uuid primary key references auth.users(id) on delete cascade,
    friend_id text unique not null check (friend_id ~ '^[1-9][0-9]{9}$'),
    display_name text not null check (char_length(display_name) between 1 and 40),
    wrapped jsonb
);

create table friends_private.relationships (
    lower_user uuid references friends_private.profiles on delete cascade,
    upper_user uuid references friends_private.profiles on delete cascade,
    requester uuid not null,
    accepted boolean not null default false,
    primary key (lower_user, upper_user),
    check (lower_user < upper_user and requester in (lower_user, upper_user))
);
create index friends_relationships_upper_idx on friends_private.relationships (upper_user);

create table friends_private.presence (
    user_id uuid references friends_private.profiles on delete cascade,
    device_id uuid,
    seen_at timestamptz not null,
    track jsonb,
    primary key (user_id, device_id)
);

create table friends_private.room_invites (
    id uuid primary key default gen_random_uuid(),
    sender uuid not null references friends_private.profiles on delete cascade,
    recipient uuid not null references friends_private.profiles on delete cascade,
    room_code text not null,
    server_url text not null,
    expires_at timestamptz not null,
    unique (sender, recipient, room_code, server_url)
);
create index friends_room_invites_recipient_idx on friends_private.room_invites (recipient, expires_at);

create table friends_private.rate_limits (
    user_id uuid references friends_private.profiles on delete cascade,
    operation text,
    window_start timestamptz not null,
    requests int not null,
    primary key (user_id, operation)
);

alter table friends_private.profiles enable row level security;
alter table friends_private.relationships enable row level security;
alter table friends_private.presence enable row level security;
alter table friends_private.room_invites enable row level security;
alter table friends_private.rate_limits enable row level security;

create function friends_private.profile_view(
    profile friends_private.profiles,
    include_activity boolean
) returns jsonb
language sql stable set search_path = ''
as $$
    select jsonb_build_object(
        'id', profile.friend_id,
        'name', profile.display_name,
        'wrappedVisible', include_activity and profile.wrapped is not null,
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

create function friends_private.take_rate(user_id uuid, operation text, max_per_minute int)
returns void
language plpgsql set search_path = ''
as $$
declare
    total int;
begin
    insert into friends_private.rate_limits as limits values ($1, $2, now(), 1)
    on conflict on constraint rate_limits_pkey do update
    set window_start = case when limits.window_start <= now() - interval '1 minute' then now() else limits.window_start end,
        requests = case when limits.window_start <= now() - interval '1 minute' then 1 else limits.requests + 1 end
    returning requests into total;

    if total > max_per_minute then
        raise exception using errcode = 'P0001', message = 'rate_limited';
    end if;
end
$$;

create function friends_private.run_action(action text, payload jsonb)
returns jsonb
language plpgsql security definer set search_path = ''
as $$
declare
    actor uuid := auth.uid();
    self friends_private.profiles;
    target friends_private.profiles;
    relationship friends_private.relationships;
    target_friend_id text := payload->>'id';
    pair_lower uuid;
    pair_upper uuid;
    profile_name text;
    code text;
    endpoint text;
    summary jsonb;
    track jsonb;
    device uuid;
    creation_attempt int;
    default_device constant uuid := '00000000-0000-0000-0000-000000000000';
begin
    if actor is null then
        raise exception using errcode = 'P0001', message = 'authentication_required';
    end if;
    if action is null or payload is null or jsonb_typeof(payload) <> 'object'
       or octet_length(payload::text) > 16000 then
        raise exception using errcode = 'P0001', message = 'invalid_input';
    end if;

    select * into self from friends_private.profiles where user_id = actor;
    if action = 'save_profile' then
        profile_name := btrim(payload->>'name');
        if profile_name is null or char_length(profile_name) not between 1 and 40
           or profile_name ~ '[[:cntrl:]]' then
            raise exception using errcode = 'P0001', message = 'invalid_profile_name';
        end if;
        if payload ? 'wrappedVisible' and jsonb_typeof(payload->'wrappedVisible') <> 'boolean' then
            raise exception using errcode = 'P0001', message = 'invalid_input';
        end if;

        for creation_attempt in 1..10 loop
            begin
                insert into friends_private.profiles as p values (
                    actor,
                    (1000000000 + (('x' || substr(replace(gen_random_uuid()::text, '-', ''), 1, 15))::bit(60)::bigint
                      % 9000000000))::text,
                    profile_name,
                    null
                )
                on conflict (user_id) do update set
                    display_name = excluded.display_name,
                    wrapped = case when payload->'wrappedVisible' = 'false'::jsonb then null else p.wrapped end
                returning * into self;
                exit;
            exception when unique_violation then
                if creation_attempt = 10 then raise; end if;
            end;
        end loop;
        return friends_private.profile_view(self, true);
    end if;

    if self.user_id is null then
        if action = 'overview' then
            return '{"me":null,"friends":[],"incoming":[],"outgoing":[],"roomInvites":[]}'::jsonb;
        end if;
        raise exception using errcode = 'P0001', message = 'profile_required';
    end if;

    if action = 'overview' then
        return (
            with peers as (
                select p, r.requester, r.accepted
                from friends_private.relationships r
                join friends_private.profiles p on p.user_id = case when r.lower_user = actor then r.upper_user else r.lower_user end
                where actor in (r.lower_user, r.upper_user)
            )
            select jsonb_build_object(
                'me', friends_private.profile_view(self, true),
                'friends', coalesce(jsonb_agg(friends_private.profile_view(p, true) order by (p).display_name, (p).friend_id) filter (where accepted), '[]'),
                'incoming', coalesce(jsonb_agg(friends_private.profile_view(p, false) order by (p).display_name, (p).friend_id) filter (where not accepted and requester <> actor), '[]'),
                'outgoing', coalesce(jsonb_agg(friends_private.profile_view(p, false) order by (p).display_name, (p).friend_id) filter (where not accepted and requester = actor), '[]'),
                'roomInvites', (
                    select coalesce(jsonb_agg(jsonb_build_object(
                        'id', i.id, 'from', friends_private.profile_view(sender_profile, true),
                        'roomCode', i.room_code, 'serverUrl', i.server_url, 'expiresAt', i.expires_at
                    ) order by i.expires_at desc), '[]')
                    from friends_private.room_invites i join friends_private.profiles sender_profile on sender_profile.user_id = i.sender
                    join friends_private.relationships r
                      on r.lower_user = least(i.sender, actor) and r.upper_user = greatest(i.sender, actor) and r.accepted
                    where i.recipient = actor and i.expires_at > now()
                )
            ) from peers
        );
    end if;

    if action = 'presence' then
        if jsonb_typeof(payload->'online') is distinct from 'boolean' then
            raise exception using errcode = 'P0001', message = 'invalid_input';
        end if;
        device := coalesce((payload->>'deviceId')::uuid, default_device);
        perform friends_private.take_rate(actor, 'presence', 120);
        delete from friends_private.presence where user_id = actor and seen_at <= now() - interval '60 seconds';
        if (payload->>'online')::boolean then
            track := nullif(payload->'track', 'null'::jsonb);
            if track is not null then
                if jsonb_typeof(track) <> 'object'
                   or jsonb_typeof(track->'title') is distinct from 'string'
                   or jsonb_typeof(track->'artist') is distinct from 'string'
                   or char_length(btrim(track->>'title')) not between 1 and 300
                   or char_length(track->>'artist') > 300 then
                    raise exception using errcode = 'P0001', message = 'invalid_track';
                end if;
                track := jsonb_build_object('title', track->>'title', 'artist', track->>'artist');
            end if;
            insert into friends_private.presence values (actor, device, now(), track)
            on conflict (user_id, device_id) do update set seen_at = excluded.seen_at, track = excluded.track;
        else
            delete from friends_private.presence where user_id = actor and device_id = device;
        end if;
        return '{}'::jsonb;
    end if;

    if action = 'publish_wrapped' then
        summary := payload->'summary';
        if jsonb_typeof(summary) is distinct from 'object'
           or jsonb_typeof(summary->'artists') is distinct from 'array'
           or jsonb_typeof(summary->'tracks') is distinct from 'array'
           or jsonb_typeof(summary->'year') is distinct from 'number'
           or jsonb_typeof(summary->'minutes') is distinct from 'number' then
            raise exception using errcode = 'P0001', message = 'invalid_wrapped';
        end if;
        if (summary->>'year') !~ '^[0-9]{4}$'
           or (summary->>'minutes') !~ '^[0-9]{1,9}$'
           or jsonb_array_length(summary->'artists') > 10 or jsonb_array_length(summary->'tracks') > 10
           or exists (
                select 1 from jsonb_array_elements((summary->'artists') || (summary->'tracks')) as item(value)
                where jsonb_typeof(value) <> 'string' or char_length(value #>> '{}') not between 1 and 300
           ) then
            raise exception using errcode = 'P0001', message = 'invalid_wrapped';
        end if;
        update friends_private.profiles set wrapped = jsonb_build_object(
            'year', summary->'year', 'minutes', summary->'minutes',
            'artists', summary->'artists', 'tracks', summary->'tracks'
        ) where user_id = actor;
        return '{}'::jsonb;
    end if;

    if action = 'dismiss_room' then
        delete from friends_private.room_invites where id = target_friend_id::uuid and recipient = actor;
        return '{}'::jsonb;
    end if;

    if action not in ('profile', 'request', 'accept', 'reject', 'cancel', 'remove', 'wrapped', 'invite_room') then
        raise exception using errcode = 'P0001', message = 'invalid_action';
    end if;

    if action in ('profile', 'request', 'invite_room') then
        perform friends_private.take_rate(actor, action, 30);
    end if;

    if target_friend_id is null or target_friend_id !~ '^[1-9][0-9]{9}$' then
        raise exception using errcode = 'P0001', message = 'invalid_friend_id';
    end if;
    select * into target from friends_private.profiles where friend_id = target_friend_id;
    if target.user_id is null then
        if action in ('profile', 'wrapped') then return null; end if;
        raise exception using errcode = 'P0001', message = 'friend_not_found';
    end if;
    if target.user_id = actor and action not in ('profile', 'wrapped') then
        raise exception using errcode = 'P0001', message = 'cannot_add_self';
    end if;

    pair_lower := least(actor, target.user_id);
    pair_upper := greatest(actor, target.user_id);

    if action = 'request' then
        -- A crossed request leaves the original sender and recipient unchanged.
        insert into friends_private.relationships (lower_user, upper_user, requester)
        values (pair_lower, pair_upper, actor)
        on conflict do nothing;
        return '{}'::jsonb;
    end if;

    if action = 'accept' then
        update friends_private.relationships set accepted = true
        where lower_user = pair_lower and upper_user = pair_upper and requester <> actor;
        if not found and not exists (
            select 1 from friends_private.relationships
            where lower_user = pair_lower and upper_user = pair_upper and accepted
        ) then
            raise exception using errcode = 'P0001', message = 'request_not_found';
        end if;
        return '{}'::jsonb;
    end if;

    if action in ('profile', 'wrapped') then
        select * into relationship from friends_private.relationships
        where lower_user = pair_lower and upper_user = pair_upper;
        if action = 'profile' then
            return friends_private.profile_view(target, coalesce(relationship.accepted, false) or actor = target.user_id);
        end if;
        return case when relationship.accepted or actor = target.user_id then target.wrapped else null end;
    end if;

    if action in ('reject', 'cancel', 'remove') then
        delete from friends_private.relationships
        where lower_user = pair_lower and upper_user = pair_upper
          and ((action = 'reject' and not accepted and requester <> actor)
            or (action = 'cancel' and not accepted and requester = actor)
            or (action = 'remove' and accepted));
        if found and action = 'remove' then
            delete from friends_private.room_invites
            where (sender = actor and recipient = target.user_id)
               or (recipient = actor and sender = target.user_id);
        end if;
        return '{}'::jsonb;
    end if;

    if action = 'invite_room' then
        select * into relationship from friends_private.relationships
        where lower_user = pair_lower and upper_user = pair_upper for share;
        if not coalesce(relationship.accepted, false) then
            raise exception using errcode = 'P0001', message = 'not_friends';
        end if;
        code := payload->>'roomCode';
        endpoint := payload->>'serverUrl';
        if code is null or code !~ '^[A-Z0-9]{8}$' or endpoint is null
           or char_length(endpoint) > 512 or endpoint !~* '^wss://[^[:space:]@]+$' then
            raise exception using errcode = 'P0001', message = 'invalid_room';
        end if;
        delete from friends_private.room_invites where sender = actor and expires_at <= now();
        insert into friends_private.room_invites (sender, recipient, room_code, server_url, expires_at)
        values (actor, target.user_id, code, endpoint, now() + interval '15 minutes')
        on conflict (sender, recipient, room_code, server_url) do update set expires_at = excluded.expires_at;
        return '{}'::jsonb;
    end if;

    raise exception using errcode = 'P0001', message = 'invalid_action';
end
$$;

-- Keep privileged logic outside the schema exposed by PostgREST.
create function public.friends_action(action text, payload jsonb default '{}'::jsonb)
returns jsonb
language sql security invoker set search_path = ''
as $$
    select friends_private.run_action(action, payload)
$$;

revoke all on schema friends_private from public, anon, authenticated;
revoke all on all tables in schema friends_private from public, anon, authenticated;
revoke execute on all functions in schema friends_private from public, anon, authenticated;
revoke execute on function public.friends_action(text, jsonb) from public, anon, authenticated;
grant usage on schema friends_private to authenticated;
grant execute on function friends_private.run_action(text, jsonb) to authenticated;
grant execute on function public.friends_action(text, jsonb) to authenticated;
