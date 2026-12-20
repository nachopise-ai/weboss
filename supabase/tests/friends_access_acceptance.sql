-- Run after all Friends migrations as the local database administrator.
begin;

insert into auth.users (id, email, raw_user_meta_data) values
    ('96000000-0000-0000-0000-000000000002', 'alice@example.test', '{"full_name":"Alice"}'),
    ('96000000-0000-0000-0000-000000000003', 'bob@example.test', '{}'),
    ('96000000-0000-0000-0000-000000000004', 'legacy@example.test', '{}');

insert into friends_private.profiles (user_id, friend_id, display_name)
values ('96000000-0000-0000-0000-000000000004', '1960000000', 'Legacy');

do $$
begin
    assert not has_function_privilege('anon', 'public.friends_action(text,jsonb)', 'execute');
    assert not has_function_privilege('authenticated', 'friends_private.run_action(text,jsonb)', 'execute');
    assert not has_function_privilege('authenticated', 'friends_private.monitored_admitted_action(text,jsonb)', 'execute');
    assert not has_function_privilege('authenticated', 'friends_private.access_list()', 'execute');
    assert not has_function_privilege('authenticated', 'friends_private.access_decide(uuid,boolean)', 'execute');
    assert not has_table_privilege('authenticated', 'friends_private.access_requests', 'select');
end
$$;

set local role authenticated;

do $$
declare
    alice constant text := '96000000-0000-0000-0000-000000000002';
    bob constant text := '96000000-0000-0000-0000-000000000003';
    legacy constant text := '96000000-0000-0000-0000-000000000004';
    first_code text;
    alice_code text;
    bob_code text;
    leading_zero_code text;
    decision jsonb;
begin
    perform set_config('request.jwt.claim.sub', legacy, true);
    assert public.friends_action('access_status') = '{"state":"none"}'::jsonb;
    begin
        perform public.friends_action('overview');
        raise exception 'An existing profile bypassed approval';
    exception when insufficient_privilege then
        assert sqlerrm = 'friends_access_required';
    end;
    perform public.friends_action('access_request');

    perform set_config('request.jwt.claim.sub', alice, true);
    assert public.friends_action('access_status') = '{"state":"none"}'::jsonb;
    begin
        perform public.friends_action('save_profile', '{"name":"Alice"}');
        raise exception 'Profile creation bypassed approval';
    exception when insufficient_privilege then
        assert sqlerrm = 'friends_access_required';
    end;
    begin
        perform public.friends_action('admin_access_list');
        raise exception 'Regular account accessed approval list';
    exception when insufficient_privilege then
        assert sqlerrm = 'friends_admin_required';
    end;
    perform public.friends_action('access_request', '{"name":"Ignored"}');
    assert public.friends_action('access_status')->>'state' = 'pending';

    perform set_config('request.jwt.claim.sub', bob, true);
    perform public.friends_action('access_request');

    reset role;
    assert friends_private.access_list() @> '[{"name":"Alice","email":"alice@example.test","state":"pending"}]'::jsonb;
    perform friends_private.access_decide(alice::uuid, false);

    set local role authenticated;
    perform set_config('request.jwt.claim.sub', alice, true);
    perform public.friends_action('access_request');
    assert public.friends_action('access_status')->>'state' = 'rejected';

    reset role;
    decision := friends_private.access_decide(alice::uuid, true);
    first_code := decision->>'code';
    assert first_code ~ '^[0-9]{6}$';
    assert (decision->>'expires_at')::timestamptz between now() + interval '48 hours' and clock_timestamp() + interval '48 hours';
    alice_code := friends_private.access_decide(alice::uuid, true)->>'code';
    bob_code := friends_private.access_decide(bob::uuid, true)->>'code';
    assert alice_code ~ '^[0-9]{6}$' and bob_code ~ '^[0-9]{6}$';
    assert alice_code <> first_code and alice_code <> bob_code;

    set local role authenticated;
    perform set_config('request.jwt.claim.sub', alice, true);
    assert public.friends_action('access_status') = '{"state":"approved"}'::jsonb;
    assert public.friends_action('access_redeem', jsonb_build_object('code', first_code))->>'error' = 'invalid_code';
    assert public.friends_action('access_redeem', jsonb_build_object('code', bob_code))->>'error' = 'invalid_code';
    assert public.friends_action('access_redeem', jsonb_build_object('code', alice_code))->>'state' = 'admitted';
    assert public.friends_action('access_redeem', jsonb_build_object('code', alice_code))->>'error' = 'invalid_code';
    assert public.friends_action('save_profile', '{"name":"Alice"}')->>'name' = 'Alice';
    begin
        perform public.friends_action('admin_access_decide', jsonb_build_object('user_id', bob, 'approve', true));
        raise exception 'An admitted user issued a code via the mobile RPC';
    exception when insufficient_privilege then
        assert sqlerrm = 'friends_admin_required';
    end;

    perform set_config('request.jwt.claim.sub', bob, true);
    for attempt in 1..5 loop
        assert public.friends_action('access_redeem', '{"code":"incorrect"}')->>'error' = 'invalid_code';
    end loop;
    assert public.friends_action('access_redeem', jsonb_build_object('code', bob_code))->>'error' = 'rate_limited';
    assert public.friends_action('access_status')->>'state' = 'expired';

    reset role;
    perform friends_private.access_decide(alice::uuid, false);
    perform friends_private.access_decide(legacy::uuid, true);
    leading_zero_code := case when bob_code = '000123' then '000124' else '000123' end;
    update friends_private.access_requests set code_hash = sha256(convert_to(leading_zero_code, 'UTF8'))
    where user_id = legacy::uuid;

    set local role authenticated;
    perform set_config('request.jwt.claim.sub', alice, true);
    assert public.friends_action('access_status')->>'state' = 'rejected';
    begin
        perform public.friends_action('overview');
        raise exception 'Revoked user retained access';
    exception when insufficient_privilege then
        assert sqlerrm = 'friends_access_required';
    end;

    perform set_config('request.jwt.claim.sub', legacy, true);
    assert public.friends_action('access_redeem', jsonb_build_object('code', leading_zero_code))->>'state' = 'admitted';
    assert public.friends_action('overview')#>>'{me,id}' = '1960000000';
end
$$;

reset role;
update friends_private.access_requests
set expires_at = now() - interval '1 second'
where user_id = '96000000-0000-0000-0000-000000000003';

set local role authenticated;
do $$
begin
    perform set_config('request.jwt.claim.sub', '96000000-0000-0000-0000-000000000003', true);
    assert public.friends_action('access_status')->>'state' = 'expired';
    assert public.friends_action('access_redeem', '{"code":"incorrect"}')->>'error' = 'invalid_code';
end
$$;

rollback;
