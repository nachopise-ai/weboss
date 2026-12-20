-- Run after the Amigos migration with a local Supabase PostgreSQL administrator.
-- The test data is rolled back by this script.
begin;

insert into auth.users (id) values
    ('92000000-0000-0000-0000-000000000001'),
    ('92000000-0000-0000-0000-000000000002'),
    ('92000000-0000-0000-0000-000000000003');
insert into friends_private.access_requests (user_id, state)
select id, 'admitted' from auth.users where id in (
    '92000000-0000-0000-0000-000000000001',
    '92000000-0000-0000-0000-000000000002',
    '92000000-0000-0000-0000-000000000003'
);

set local role authenticated;

do $$
declare
    alice_user constant text := '92000000-0000-0000-0000-000000000001';
    bob_user constant text := '92000000-0000-0000-0000-000000000002';
    carol_user constant text := '92000000-0000-0000-0000-000000000003';
    device_a constant text := '92000000-0000-0000-0000-000000000004';
    device_b constant text := '92000000-0000-0000-0000-000000000005';
    alice text;
    bob text;
    carol text;
    invite text;
    result jsonb;
    wrapped constant jsonb := '{"year":2026,"minutes":150,"artists":["Artista"],"tracks":["Canción"],"history":["private"]}';
begin
    perform set_config('request.jwt.claim.sub', alice_user, true);
    if public.friends_action('overview')->'me' is distinct from 'null'::jsonb then
        raise exception 'Unexpected preexisting Alice';
    end if;
    alice := public.friends_action('save_profile', '{"name":"Alice"}')->>'id';
    if alice !~ '^[1-9][0-9]{9}$' or alice is null then raise exception 'Invalid ID'; end if;
    if public.friends_action('save_profile', '{"name":"Alicia"}')->>'id' is distinct from alice then
        raise exception 'Renaming changed friend ID';
    end if;
    perform public.friends_action('publish_wrapped', jsonb_build_object('summary', wrapped));
    perform public.friends_action('presence', jsonb_build_object(
        'online', true, 'deviceId', device_a, 'track', '{"title":"Track","artist":"Artist"}'::jsonb
    ));

    perform set_config('request.jwt.claim.sub', bob_user, true);
    bob := public.friends_action('save_profile', '{"name":"Bob"}')->>'id';
    if bob is null or bob = alice then raise exception 'Duplicate or missing ID'; end if;
    perform public.friends_action('request', jsonb_build_object('id', alice));
    perform public.friends_action('request', jsonb_build_object('id', alice));
    begin
        perform public.friends_action('accept', jsonb_build_object('id', alice));
        raise exception 'Requester was able to accept';
    exception when raise_exception then
        if sqlerrm <> 'request_not_found' then raise; end if;
    end;
    result := public.friends_action('profile', jsonb_build_object('id', alice));
    if result->'online' is distinct from 'false'::jsonb or result->'track' is distinct from 'null'::jsonb then
        raise exception 'Pending request can see listening activity';
    end if;
    if public.friends_action('wrapped', jsonb_build_object('id', alice)) is not null then
        raise exception 'Pending request can read Wrapped';
    end if;

    perform set_config('request.jwt.claim.sub', alice_user, true);
    perform public.friends_action('request', jsonb_build_object('id', bob));
    result := public.friends_action('overview');
    if jsonb_array_length(result->'incoming') <> 1 or jsonb_array_length(result->'friends') <> 0 then
        raise exception 'Crossed request duplicated or accepted itself';
    end if;
    perform public.friends_action('accept', jsonb_build_object('id', bob));
    perform public.friends_action('accept', jsonb_build_object('id', bob));
    perform public.friends_action('presence', jsonb_build_object('online', true, 'deviceId', device_b));
    perform public.friends_action('presence', jsonb_build_object('online', false, 'deviceId', device_b));
    perform public.friends_action('invite_room', jsonb_build_object(
        'id', bob, 'roomCode', 'ABCDEFG1', 'serverUrl', 'wss://example.invalid/ws'
    ));

    perform set_config('request.jwt.claim.sub', bob_user, true);
    result := public.friends_action('overview');
    if jsonb_array_length(result->'friends') <> 1 or result #>> '{friends,0,track,title}' is distinct from 'Track' then
        raise exception 'Accepted friend did not see active track';
    end if;
    invite := result #>> '{roomInvites,0,id}';
    if invite is null then raise exception 'Room invite missing'; end if;
    result := public.friends_action('wrapped', jsonb_build_object('id', alice));
    if result->'minutes' is distinct from '150'::jsonb or result ? 'history' then
        raise exception 'Wrapped field allowlist failed';
    end if;

    perform set_config('request.jwt.claim.sub', carol_user, true);
    carol := public.friends_action('save_profile', '{"name":"Carol"}')->>'id';
    perform public.friends_action('dismiss_room', jsonb_build_object('id', invite));
    if public.friends_action('wrapped', jsonb_build_object('id', alice)) is not null then
        raise exception 'Unrelated account read Wrapped';
    end if;
    if public.friends_action('overview')->'roomInvites' is distinct from '[]'::jsonb then
        raise exception 'Unrelated account read room invite';
    end if;
    begin
        perform public.friends_action('invite_room', jsonb_build_object(
            'id', bob, 'roomCode', 'ABCDEFG1', 'serverUrl', 'wss://example.invalid/ws'
        ));
        raise exception 'Non-friend was able to send a room invite';
    exception when raise_exception then
        if sqlerrm <> 'not_friends' then raise; end if;
    end;
    begin
        perform 1 from friends_private.profiles;
        raise exception 'Direct profile table access succeeded';
    exception when insufficient_privilege then null;
    end;

    perform set_config('request.jwt.claim.sub', alice_user, true);
    perform public.friends_action('save_profile', '{"name":"Alicia","wrappedVisible":false}');
    perform public.friends_action('request', jsonb_build_object('id', carol));
    perform set_config('request.jwt.claim.sub', carol_user, true);
    perform public.friends_action('reject', jsonb_build_object('id', alice));
    if public.friends_action('overview')->'incoming' is distinct from '[]'::jsonb then
        raise exception 'Request still incoming after rejection';
    end if;
    perform public.friends_action('request', jsonb_build_object('id', alice));
    perform public.friends_action('cancel', jsonb_build_object('id', alice));
    if public.friends_action('overview')->'outgoing' is distinct from '[]'::jsonb then
        raise exception 'Request still outgoing after cancellation';
    end if;
    perform set_config('request.jwt.claim.sub', bob_user, true);
    if public.friends_action('wrapped', jsonb_build_object('id', alice)) is not null then
        raise exception 'Wrapped visible after privacy change';
    end if;
    if public.friends_action('overview') #>> '{roomInvites,0,id}' is distinct from invite then
        raise exception 'Non-recipient dismissed room invite';
    end if;
    perform public.friends_action('remove', jsonb_build_object('id', alice));
    result := public.friends_action('overview');
    if result->'friends' is distinct from '[]'::jsonb or result->'roomInvites' is distinct from '[]'::jsonb then
        raise exception 'Removing friend left visible activity or room invite';
    end if;
end
$$;

reset role;
update friends_private.presence
set seen_at = now() - interval '65 seconds'
where user_id = '92000000-0000-0000-0000-000000000001';

insert into friends_private.relationships
values (
    '92000000-0000-0000-0000-000000000001',
    '92000000-0000-0000-0000-000000000002',
    '92000000-0000-0000-0000-000000000001',
    true
);

insert into friends_private.room_invites (sender, recipient, room_code, server_url, expires_at)
values (
    '92000000-0000-0000-0000-000000000001',
    '92000000-0000-0000-0000-000000000002',
    'EXPIRED1', 'wss://example.invalid/ws', now() - interval '1 minute'
);

insert into friends_private.rate_limits values
    ('92000000-0000-0000-0000-000000000002', 'request', now(), 30)
on conflict on constraint rate_limits_pkey do update set window_start = now(), requests = 30;

set local role authenticated;
do $$
declare
    result jsonb;
begin
    perform set_config('request.jwt.claim.sub', '92000000-0000-0000-0000-000000000002', true);
    result := public.friends_action('overview');
    if result #> '{friends,0,online}' is distinct from 'false'::jsonb
        or result #> '{friends,0,track}' is distinct from 'null'::jsonb
        or result->'roomInvites' is distinct from '[]'::jsonb then
        raise exception 'Expired presence or invitation still visible';
    end if;
    begin
        perform public.friends_action('request', jsonb_build_object('id', result #>> '{friends,0,id}'));
        raise exception 'Request limit failed';
    exception when raise_exception then
        if sqlerrm <> 'rate_limited' then raise; end if;
    end;
end
$$;


reset role;
set local role anon;
do $$
begin
    begin
        perform public.friends_action('overview');
        raise exception 'Anonymous API request succeeded';
    exception when insufficient_privilege then null;
    end;
end
$$;

rollback;
