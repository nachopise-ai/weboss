insert into auth.users (id) values
    ('95000000-0000-0000-0000-000000000001'),
    ('95000000-0000-0000-0000-000000000002'),
    ('95000000-0000-0000-0000-000000000003');
insert into friends_private.access_requests (user_id, state)
select id, 'admitted' from auth.users where id in (
    '95000000-0000-0000-0000-000000000001',
    '95000000-0000-0000-0000-000000000002',
    '95000000-0000-0000-0000-000000000003'
);
set local role authenticated;
do $$
declare
    alice_user constant text := '95000000-0000-0000-0000-000000000001';
    bob_user constant text := '95000000-0000-0000-0000-000000000002';
    stranger_user constant text := '95000000-0000-0000-0000-000000000003';
    played constant jsonb := '{"online":true,"track":{"title":"Song","artist":"Artist"}}';
    summary constant jsonb := '{"year":2026,"minutes":25,"artists":["Artist"],"tracks":["Song"]}';
    alice jsonb;
    bob jsonb;
    peer jsonb;
begin
    perform set_config('request.jwt.claim.sub', alice_user, true);
    alice := public.friends_action('save_profile', '{"name":"Alice"}');
    assert alice->>'liveTrackVisible' = 'true';
    assert alice->>'wrappedSaved' = 'false';
    perform public.friends_action('publish_wrapped', jsonb_build_object('summary', summary));
    perform public.friends_action('presence', played);

    perform set_config('request.jwt.claim.sub', bob_user, true);
    bob := public.friends_action('save_profile', '{"name":"Bob"}');
    perform public.friends_action('request', jsonb_build_object('id', alice->>'id'));
    perform set_config('request.jwt.claim.sub', alice_user, true);
    perform public.friends_action('accept', jsonb_build_object('id', bob->>'id'));

    perform set_config('request.jwt.claim.sub', bob_user, true);
    peer := public.friends_action('profile', jsonb_build_object('id', alice->>'id'));
    assert peer->>'online' = 'true' and peer->'track' = played->'track';
    assert peer->>'liveTrackVisible' is null;
    assert public.friends_action('wrapped', jsonb_build_object('id', alice->>'id')) = summary;

    perform set_config('request.jwt.claim.sub', alice_user, true);
    peer := public.friends_action('save_privacy', '{"liveTrackVisible":false,"wrappedVisible":false,"online":false}');
    assert peer->>'wrappedSaved' = 'true' and peer->>'wrappedVisible' = 'false';
    perform public.friends_action('presence', played);
    perform public.friends_action('save_profile', '{"name":"Alice renamed"}');

    perform set_config('request.jwt.claim.sub', bob_user, true);
    peer := public.friends_action('overview')->'friends'->0;
    assert peer->>'online' = 'true' and peer->'track' = 'null'::jsonb;
    assert peer->>'wrappedVisible' = 'false';
    assert public.friends_action('wrapped', jsonb_build_object('id', alice->>'id')) is null;

    perform set_config('request.jwt.claim.sub', alice_user, true);
    perform public.friends_action('save_privacy', '{"liveTrackVisible":true,"wrappedVisible":true}');
    perform set_config('request.jwt.claim.sub', bob_user, true);
    peer := public.friends_action('profile', jsonb_build_object('id', alice->>'id'));
    assert peer->>'online' = 'true' and peer->'track' = 'null'::jsonb;
    assert public.friends_action('wrapped', jsonb_build_object('id', alice->>'id')) = summary;

    perform set_config('request.jwt.claim.sub', alice_user, true);
    perform public.friends_action('presence', played);
    perform set_config('request.jwt.claim.sub', bob_user, true);
    peer := public.friends_action('profile', jsonb_build_object('id', alice->>'id'));
    assert peer->'track' = played->'track';

    perform set_config('request.jwt.claim.sub', stranger_user, true);
    perform public.friends_action('save_profile', '{"name":"Other"}');
    assert public.friends_action('wrapped', jsonb_build_object('id', alice->>'id')) is null;
    peer := public.friends_action('profile', jsonb_build_object('id', alice->>'id'));
    assert peer->'track' = 'null'::jsonb and coalesce(peer->>'wrappedVisible', 'false') = 'false';
end
$$;
reset role;

do $$
begin
    assert not exists (
        select from friends_private.presence p
        join friends_private.profiles profile on profile.user_id = p.user_id
        where p.track is not null and not profile.live_track_visible
    );
end
$$;
