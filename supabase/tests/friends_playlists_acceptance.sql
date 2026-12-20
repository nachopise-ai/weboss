-- Apply the migrations before running within a transaction that will be rolled back.
insert into auth.users (id) values
    ('94000000-0000-0000-0000-000000000001'),
    ('94000000-0000-0000-0000-000000000002'),
    ('94000000-0000-0000-0000-000000000003');
insert into friends_private.access_requests (user_id, state)
select id, 'admitted' from auth.users where id in (
    '94000000-0000-0000-0000-000000000001',
    '94000000-0000-0000-0000-000000000002',
    '94000000-0000-0000-0000-000000000003'
);
set local role authenticated;
do $$
declare
    alice_user constant text := '94000000-0000-0000-0000-000000000001';
    bob_user constant text := '94000000-0000-0000-0000-000000000002';
    stranger_user constant text := '94000000-0000-0000-0000-000000000003';
    alice text;
    bob text;
    collection_id text;
    data jsonb;
    track constant jsonb := '{"id":"0123456789a","title":"First track","artist":"One","localPath":"private"}';
    library constant jsonb := '{"sourceId":"my_playlist","name":"Road trip"}';
begin
    perform set_config('request.jwt.claim.sub', alice_user, true);
    alice := public.friends_action('save_profile', '{"name":"Alice"}')->>'id';
    assert public.friends_action('playlists_settings')->>'visible' = 'false';

    perform set_config('request.jwt.claim.sub', bob_user, true);
    bob := public.friends_action('save_profile', '{"name":"Bob"}')->>'id';
    perform public.friends_action('request', jsonb_build_object('id', alice));

    perform set_config('request.jwt.claim.sub', alice_user, true);
    perform public.friends_action('accept', jsonb_build_object('id', bob));
    perform public.friends_action('playlist_publish', library || jsonb_build_object('tracks', jsonb_build_array(track, track)));
    assert jsonb_array_length(public.friends_action('playlists_settings')->'published') = 1;
    begin
        perform public.friends_action('playlist_publish', library || '{"tracks":[{"id":"file://private","title":"Private","artist":""}]}');
        raise exception 'Local file reference was accepted';
    exception when sqlstate 'P0001' then
        assert sqlerrm = 'invalid_playlist';
    end;

    perform set_config('request.jwt.claim.sub', bob_user, true);
    assert public.friends_action('friend_playlists', jsonb_build_object('friendId', alice)) = '[]';

    perform set_config('request.jwt.claim.sub', alice_user, true);
    perform public.friends_action('playlists_visibility', '{"visible":true}');

    perform set_config('request.jwt.claim.sub', bob_user, true);
    data := public.friends_action('friend_playlists', jsonb_build_object('friendId', alice));
    assert (data->0->>'songCount')::integer = 2;
    assert not (data->0 ? 'tracks');
    collection_id := data->0->>'id';
    data := public.friends_action('friend_playlist', jsonb_build_object('friendId', alice, 'id', collection_id));
    assert data->'tracks' = jsonb_build_array(track - 'localPath', track - 'localPath');
    assert public.friends_action('friend_playlist', jsonb_build_object('friendId', bob, 'id', collection_id)) is null;
    perform public.friends_action('playlist_unpublish', '{"sourceId":"my_playlist"}');
    assert public.friends_action('friend_playlist', jsonb_build_object('friendId', alice, 'id', collection_id)) is not null;

    perform set_config('request.jwt.claim.sub', stranger_user, true);
    perform public.friends_action('save_profile', '{"name":"Other"}');
    assert public.friends_action('friend_playlist', jsonb_build_object('friendId', alice, 'id', collection_id)) is null;

    perform set_config('request.jwt.claim.sub', alice_user, true);
    perform public.friends_action('playlists_visibility', '{"visible":false}');
    perform set_config('request.jwt.claim.sub', bob_user, true);
    assert public.friends_action('friend_playlist', jsonb_build_object('friendId', alice, 'id', collection_id)) is null;

    perform set_config('request.jwt.claim.sub', alice_user, true);
    perform public.friends_action('playlists_visibility', '{"visible":true}');
    perform public.friends_action('playlist_unpublish', '{"sourceId":"my_playlist"}');
    perform set_config('request.jwt.claim.sub', bob_user, true);
    assert public.friends_action('friend_playlist', jsonb_build_object('friendId', alice, 'id', collection_id)) is null;
end
$$;
reset role;

