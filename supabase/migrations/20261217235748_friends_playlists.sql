alter table friends_private.profiles
    add column playlists_visible boolean not null default false;

create table friends_private.shared_playlists (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references friends_private.profiles(user_id) on delete cascade,
    source_id text not null check (char_length(source_id) between 1 and 128),
    name text not null check (char_length(name) between 1 and 160),
    tracks jsonb not null,
    unique (owner_id, source_id)
);
alter table friends_private.shared_playlists enable row level security;
revoke all on friends_private.shared_playlists from public, anon, authenticated;

create function friends_private.playlist_action(action text, payload jsonb)
returns jsonb
language plpgsql set search_path = ''
as $$
declare
    actor uuid := auth.uid();
    owner_profile friends_private.profiles;
    peer friends_private.profiles;
    source text := payload->>'sourceId';
    title text := btrim(payload->>'name');
    tracks jsonb := payload->'tracks';
begin
    if actor is null then
        raise exception using errcode = '42501', message = 'authentication_required';
    end if;
    select * into owner_profile from friends_private.profiles where user_id = actor;
    if not found then
        raise exception using errcode = 'P0001', message = 'profile_required';
    end if;

    if action = 'playlists_settings' then
        return jsonb_build_object('visible', owner_profile.playlists_visible, 'published', coalesce((
            select jsonb_agg(jsonb_build_object('sourceId', p.source_id, 'name', p.name) order by p.name)
            from friends_private.shared_playlists p where p.owner_id = actor
        ), '[]'::jsonb));
    elsif action = 'playlists_visibility' then
        if jsonb_typeof(payload->'visible') is distinct from 'boolean' then
            raise exception using errcode = 'P0001', message = 'invalid_playlist';
        end if;
        update friends_private.profiles set playlists_visible = (payload->>'visible')::boolean where user_id = actor;
        return '{}'::jsonb;
    elsif action = 'playlist_unpublish' then
        delete from friends_private.shared_playlists where owner_id = actor and source_id = source;
        return '{}'::jsonb;
    elsif action = 'playlist_publish' then
        perform friends_private.take_rate(actor, 'playlist_publish', 15);
        if source is null or char_length(source) not between 1 and 128
            or title is null or char_length(title) not between 1 and 160
            or jsonb_typeof(tracks) is distinct from 'array' then
            raise exception using errcode = 'P0001', message = 'invalid_playlist';
        end if;
        if jsonb_array_length(tracks) not between 1 and 1000 or octet_length(tracks::text) > 300000 then
            raise exception using errcode = 'P0001', message = 'playlist_size';
        end if;
        if exists (
            select from jsonb_array_elements(tracks) t
            where jsonb_typeof(t) is distinct from 'object'
               or jsonb_typeof(t->'id') is distinct from 'string' or (t->>'id') !~ '^[A-Za-z0-9_-]{11}$'
               or jsonb_typeof(t->'title') is distinct from 'string' or char_length(btrim(t->>'title')) not between 1 and 160
               or jsonb_typeof(t->'artist') is distinct from 'string' or char_length(t->>'artist') > 160
        ) then
            raise exception using errcode = 'P0001', message = 'invalid_playlist';
        end if;
        select jsonb_agg(jsonb_build_object('id', t->>'id', 'title', t->>'title', 'artist', t->>'artist') order by ord)
        into tracks from jsonb_array_elements(tracks) with ordinality as item(t, ord);
        perform 1 from friends_private.profiles where user_id = actor for update;
        if (select count(*) from friends_private.shared_playlists where owner_id = actor and source_id <> source) >= 50 then
            raise exception using errcode = 'P0001', message = 'playlist_limit';
        end if;
        insert into friends_private.shared_playlists(owner_id, source_id, name, tracks)
            values(actor, source, title, tracks)
        on conflict (owner_id, source_id) do update set name = excluded.name, tracks = excluded.tracks;
        return '{}'::jsonb;
    end if;

    select * into peer from friends_private.profiles where friend_id = payload->>'friendId';
    if not found or not peer.playlists_visible or not exists (
        select from friends_private.relationships
        where lower_user = least(actor, peer.user_id) and upper_user = greatest(actor, peer.user_id) and accepted
    ) then
        if action = 'friend_playlists' then return '[]'::jsonb; end if;
        return null;
    end if;
    if action = 'friend_playlists' then
        return coalesce((
            select jsonb_agg(jsonb_build_object('id', p.id, 'name', p.name, 'songCount', jsonb_array_length(p.tracks)) order by p.name)
            from friends_private.shared_playlists p where p.owner_id = peer.user_id
        ), '[]'::jsonb);
    end if;
    return (
        select jsonb_build_object('id', p.id, 'name', p.name, 'tracks', p.tracks)
        from friends_private.shared_playlists p where p.owner_id = peer.user_id and p.id::text = payload->>'id'
    );
end
$$;

revoke execute on function friends_private.playlist_action(text, jsonb) from public, anon, authenticated;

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
    elsif action in ('playlists_settings', 'playlists_visibility', 'playlist_publish', 'playlist_unpublish', 'friend_playlists', 'friend_playlist') then
        answer := friends_private.playlist_action(action, payload);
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
