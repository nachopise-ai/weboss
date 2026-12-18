-- Run after the original acceptance assertions in the same transaction, before rollback.
reset role;
update friends_private.client_policy set mode = 'saver';
set local role authenticated;
do $$
begin
    perform set_config('request.jwt.claim.sub', '92000000-0000-0000-0000-000000000001', true);
    assert public.friends_action('overview')->>'policy' = 'saver', 'Policy must reach WeBoss';
    assert public.friends_action('presence', '{"online":true}')->>'policy' = 'saver';
    begin
        perform friends_private.admin_snapshot();
        raise exception 'Authenticated friend can access administrator metrics';
    exception when insufficient_privilege then null;
    end;
end $$;
reset role;
do $$
declare report jsonb;
begin
    report := friends_private.admin_snapshot();
    assert report->>'mode' = 'saver';
    assert (report->>'registered')::int = 3;
    assert exists (
        select 1 from jsonb_array_elements(report->'usage') activity
        where activity->>'operation' = 'overview' and (activity->>'bytes')::int > 0
    ), 'Friends traffic must be metered';
end $$;

