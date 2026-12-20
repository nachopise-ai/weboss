-- Run with the Friends migrations applied in a transaction which will be rolled back.
insert into auth.users (id) values
    ('93000000-0000-0000-0000-000000000001'),
    ('93000000-0000-0000-0000-000000000002'),
    ('93000000-0000-0000-0000-000000000003');
insert into friends_private.access_requests (user_id, state)
select id, 'admitted' from auth.users where id in (
    '93000000-0000-0000-0000-000000000001',
    '93000000-0000-0000-0000-000000000002',
    '93000000-0000-0000-0000-000000000003'
);
set local role authenticated;
do $$
declare
    alice_user constant text := '93000000-0000-0000-0000-000000000001';
    bob_user constant text := '93000000-0000-0000-0000-000000000002';
    unknown_user constant text := '93000000-0000-0000-0000-000000000003';
    alice text;
    bob text;
    revision text;
    avatar_payload jsonb;
    -- Representative JPEG-shaped payload used to exercise access and size checks.
    picture constant text := '/9j/' || repeat('A', 48);
begin
    perform set_config('request.jwt.claim.sub', alice_user, true);
    alice := public.friends_action('save_profile', '{"name":"Alice"}')->>'id';
    revision := public.friends_action('save_avatar', jsonb_build_object('image', picture))->>'avatarRevision';
    assert revision is not null;
    avatar_payload := jsonb_build_object('id', alice, 'revision', revision);
    assert public.friends_action('avatar', avatar_payload) = to_jsonb(picture);
    assert public.friends_action('overview')->'me'->>'avatarRevision' = revision;

    perform set_config('request.jwt.claim.sub', unknown_user, true);
    perform public.friends_action('save_profile', '{"name":"Other"}');
    assert public.friends_action('avatar', avatar_payload) is null;
    assert public.friends_action('profile', jsonb_build_object('id', alice))->>'avatarRevision' is null;

    perform set_config('request.jwt.claim.sub', bob_user, true);
    bob := public.friends_action('save_profile', '{"name":"Bob"}')->>'id';
    perform public.friends_action('request', jsonb_build_object('id', alice));
    assert public.friends_action('avatar', avatar_payload) is null;

    perform set_config('request.jwt.claim.sub', alice_user, true);
    perform public.friends_action('accept', jsonb_build_object('id', bob));

    perform set_config('request.jwt.claim.sub', bob_user, true);
    assert public.friends_action('avatar', avatar_payload) = to_jsonb(picture);
    assert public.friends_action('overview')->'friends'->0->>'avatarRevision' = revision;
    assert not (public.friends_action('overview')->'friends'->0 ? 'avatar_jpeg');

    perform set_config('request.jwt.claim.sub', alice_user, true);
    assert public.friends_action('save_avatar', '{"image":null}')->>'avatarRevision' is null;
    assert public.friends_action('avatar', avatar_payload) is null;
    begin
        perform public.friends_action('save_avatar', '{"image":"invalid"}');
        raise exception 'Invalid image accepted';
    exception when sqlstate 'P0001' then
        assert sqlerrm = 'invalid_avatar';
    end;
end $$;
reset role;

