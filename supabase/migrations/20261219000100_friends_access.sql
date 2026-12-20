create table if not exists friends_private.access_requests (
    user_id uuid primary key references auth.users(id) on delete cascade,
    requested_at timestamptz not null default now(),
    state text not null default 'pending' check (state in ('pending', 'approved', 'rejected', 'admitted')),
    code_hash bytea,
    expires_at timestamptz,
    attempts int not null default 0 check (attempts between 0 and 5),
    check ((state = 'approved' and code_hash is not null and expires_at is not null)
        or (state <> 'approved' and code_hash is null and expires_at is null))
);

-- An earlier deployment used a rolling attempt window and longer codes.
-- Keep admitted accounts and let the administrator issue new codes for any outstanding approvals.
do $$
begin
    if to_regclass('friends_private.access_requests_code_hash_key') is null and exists (
        select 1 from information_schema.columns
        where table_schema = 'friends_private' and table_name = 'access_requests'
          and column_name = 'attempt_window'
    ) then
        update friends_private.access_requests
        set state = 'pending', code_hash = null, expires_at = null, attempts = 0
        where state = 'approved';
    end if;
end
$$;
create unique index if not exists access_requests_code_hash_key on friends_private.access_requests (code_hash);

alter table friends_private.access_requests enable row level security;
revoke all on friends_private.access_requests
    from public, anon, authenticated, service_role;

create or replace function friends_private.access_list()
returns jsonb
language sql stable set search_path = ''
as $$
    select coalesce(jsonb_agg(jsonb_build_object(
        'user_id', r.user_id,
        'name', left(coalesce(nullif(u.raw_user_meta_data->>'full_name', ''),
                              nullif(u.raw_user_meta_data->>'name', ''), u.email, ''), 160),
        'email', u.email,
        'state', case when r.state = 'approved' and (r.expires_at <= now() or r.attempts >= 5)
                      then 'expired' else r.state end,
        'requested_at', r.requested_at
    ) order by r.requested_at desc, r.user_id), '[]'::jsonb)
    from friends_private.access_requests r
    join auth.users u on u.id = r.user_id
$$;

create or replace function friends_private.access_decide(target_user uuid, approve boolean)
returns jsonb
language plpgsql set search_path = ''
as $$
declare
    clear_code text;
    deadline timestamptz;
    code_number integer;
    previous_hash bytea;
begin
    if target_user is null or approve is null then
        raise exception using errcode = '22023', message = 'invalid_input';
    end if;
    select r.code_hash into previous_hash
    from friends_private.access_requests r
    where r.user_id = target_user and (not approve or r.state <> 'admitted')
    for update;
    if not found then
        raise exception using errcode = 'P0001', message = 'access_request_unavailable';
    end if;
    if not approve then
        update friends_private.access_requests
        set state = 'rejected', code_hash = null, expires_at = null, attempts = 0
        where user_id = target_user;
        delete from friends_private.presence where user_id = target_user;
        return '{}'::jsonb;
    end if;

    deadline := clock_timestamp() + interval '48 hours';
    loop
        -- The first 24 bits of a random UUID contain no version or variant bits.
        code_number := ('x' || left(gen_random_uuid()::text, 6))::bit(24)::integer;
        continue when code_number >= 16000000;
        clear_code := lpad((code_number % 1000000)::text, 6, '0');
        continue when sha256(convert_to(clear_code, 'UTF8')) = previous_hash;
        begin
            update friends_private.access_requests
            set state = 'approved', code_hash = sha256(convert_to(clear_code, 'UTF8')),
                expires_at = deadline, attempts = 0
            where user_id = target_user;
            exit;
        exception when unique_violation then
            -- A code can be outstanding for only one account at a time.
        end;
    end loop;
    return jsonb_build_object('code', clear_code, 'expires_at', deadline);
end
$$;

create or replace function friends_private.access_redeem(actor uuid, supplied_code text)
returns jsonb
language plpgsql set search_path = ''
as $$
declare
    request friends_private.access_requests;
    attempt_time timestamptz;
begin
    select * into request from friends_private.access_requests
    where user_id = actor for update;

    if request.state is distinct from 'approved' then
        return '{"error":"invalid_code"}'::jsonb;
    end if;

    attempt_time := clock_timestamp();
    if request.expires_at <= attempt_time then
        return '{"error":"invalid_code"}'::jsonb;
    end if;
    if request.attempts >= 5 then
        return '{"error":"rate_limited"}'::jsonb;
    end if;

    if supplied_code ~ '^[0-9]{6}$'
       and request.code_hash = sha256(convert_to(supplied_code, 'UTF8')) then
        update friends_private.access_requests
        set state = 'admitted', code_hash = null, expires_at = null
        where user_id = actor;
        return '{"state":"admitted"}'::jsonb;
    end if;

    -- Return invalid attempts normally so their count commits with the RPC.
    update friends_private.access_requests
    set attempts = attempts + 1
    where user_id = actor;
    return '{"error":"invalid_code"}'::jsonb;
end
$$;

do $$
begin
    if to_regprocedure('friends_private.monitored_action(text,jsonb)') is not null then
        alter function friends_private.monitored_action(text, jsonb) rename to monitored_admitted_action;
    end if;
end
$$;

create or replace function public.friends_action(action text, payload jsonb default '{}'::jsonb)
returns jsonb
language plpgsql security definer set search_path = ''
as $$
declare
    actor uuid := auth.uid();
    access_state text;
begin
    if actor is null then
        raise exception using errcode = '42501', message = 'authentication_required';
    end if;
    if action in ('access_status', 'access_request', 'access_redeem')
       and (jsonb_typeof(payload) is distinct from 'object' or octet_length(payload::text) > 16000) then
        raise exception using errcode = '22023', message = 'invalid_input';
    end if;

    if action in ('admin_access_list', 'admin_access_decide') then
        raise exception using errcode = '42501', message = 'friends_admin_required';
    end if;

    select case when state = 'approved' and (expires_at <= now() or attempts >= 5)
                then 'expired' else state end
    into access_state from friends_private.access_requests where user_id = actor;

    case action
        when 'access_status' then
            return jsonb_build_object('state', coalesce(access_state, 'none'));
        when 'access_request' then
            if access_state is distinct from 'admitted' then
                insert into friends_private.access_requests (user_id) values (actor)
                on conflict (user_id) do nothing;
            end if;
            return '{}'::jsonb;
        when 'access_redeem' then
            return friends_private.access_redeem(actor, btrim(payload->>'code'));
        else
            -- Serialize active Friends operations with an administrator's revocation.
            perform 1 from friends_private.access_requests
            where user_id = actor and state = 'admitted' for share;
            if not found then
                raise exception using errcode = '42501', message = 'friends_access_required';
            end if;
            return friends_private.monitored_admitted_action(action, payload);
    end case;
end
$$;

revoke all on all functions in schema friends_private from public, anon, authenticated, service_role;
revoke usage on schema friends_private from public, anon, authenticated, service_role;
revoke all on function public.friends_action(text, jsonb) from public, anon, authenticated, service_role;
grant execute on function public.friends_action(text, jsonb) to authenticated;
