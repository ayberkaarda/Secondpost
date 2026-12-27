-- Gives the demo tenant three days that never were, so that the console has something to show: a warehouse that answers
-- 500 since almost three days, a CRM that stopped answering less than an hour ago, and a ledger without any trouble.
-- From then on everything that happens is real. Runs after seed.sh, only touches the demo tenant, and does nothing if
-- there is something old already. It is one transaction, so an interrupted run leaves nothing behind.
begin;

-- As in domain.Ids: the time and then chance.
create function sample_id(prefix text, at timestamptz) returns text language sql volatile as
$$
select prefix || '_' || string_agg(substr('0123456789abcdefghjkmnpqrstvwxyz', 1 + case
           when place <= 10 then (floor(extract(epoch from at) * 1000)::bigint >> (5 * (10 - place))) & 31
           else floor(random() * 32)::bigint end::int, 1), '' order by place)
  from generate_series(1, 26) place
$$;

-- The signatures look like real ones, but nobody can check them any more anyway: they are too old.
create function sample_headers(message text, at timestamptz, signatures int) returns jsonb language sql volatile as
$$
select jsonb_build_object('Webhook-Id', message, 'Webhook-Timestamp', floor(extract(epoch from at))::bigint::text,
       'Webhook-Signature', string_agg('v1,' || encode(sha256((message || at || n)::bytea), 'base64'), ' '))
  from generate_series(1, signatures) n
$$;

do
$$
declare
    demo constant bigint := (select id from tenant where name = 'fennbrook-billing');
    warehouse constant text := (select id from endpoint where tenant_id = demo and url like '%warehouse.test%' and deleted_at is null);
    crm constant text := (select id from endpoint where tenant_id = demo and url like '%crm.example.com%' and deleted_at is null);
    ledger constant text := (select id from endpoint where tenant_id = demo and url like '%ledger.example.com%' and deleted_at is null);

    -- Events in each hour of a day.
    payments constant int[] := '{4,4,4,4,5,3,5,4,4,4,4,5,3,5,4,4,4,3,4,4,3,4,4}';
    invoices constant int[] := '{2,3,3,3,3,3,2,3,4,2,3,3,3,2,4,2,3,3,2,4,2,3,3}';
    customers constant int[] := '{1,2,0,2,0,2,1,2,1,2,1,0,2,2,1,1,2,0,2,0,2,1,2}';
    -- The schedule of the server, in minutes.
    waits constant int[] := '{1,3,8,30,75,260}';

    broken constant timestamptz := now() - interval '67 hours 45 minutes';
    silent_since constant timestamptz := now() - interval '45 minutes';
    rotated constant timestamptz := now() - interval '29 hours';

    problem record;
    event record;
    target text;
    message_id text;
    delivery_id text;
    sent timestamptz;
    tried int;
    signatures int;
    first_failure timestamptz;
begin
    if warehouse is null or crm is null or ledger is null then
        raise notice 'Without the endpoints of seed.sh there is no history.';
        return;
    end if;
    if exists (select from message where tenant_id = demo and accepted_at < now() - interval '1 day') then
        raise notice 'The history is already there.';
        return;
    end if;

    -- What the warehouse answers now is what it always answered.
    for _ in 1 .. 60 loop
        select a.excerpt, a.bytes into problem
          from attempt a join delivery d on d.tenant_id = a.tenant_id and d.id = a.delivery_id
         where d.tenant_id = demo and d.endpoint_id = warehouse and a.status = 500 limit 1;
        exit when found;
        perform pg_sleep(0.5);
    end loop;
    if problem is null then
        raise exception 'The warehouse has not answered yet.';
    end if;

    perform setseed(0.4);
    update endpoint set created_at = now() - interval '40 days' + case id
               when warehouse then interval '0' when crm then interval '1 hour' else interval '2 hours' end
     where tenant_id = demo and id in (warehouse, crm, ledger);
    update signing_secret
       set created_at = case when expires_at is null and endpoint_id = warehouse then rotated else now() - interval '40 days' end,
           expires_at = rotated + (expires_at - created_at)
     where tenant_id = demo;

    for event in
        with day (hour, types) as (
            select h, array_fill('payment.succeeded'::text, array[payments[24 - h % 24]])
                      || (select array_agg(case when i % 2 = 0 then 'invoice.finalized' else 'invoice.paid' end)
                            from generate_series(1, invoices[24 - h % 24]) i)
                      || coalesce((select array_agg(case when (h + i) % 3 = 0 then 'customer.created' else 'customer.updated' end)
                            from generate_series(1, customers[24 - h % 24]) i), '{}')
              from generate_series(1, 71) h
             where h % 24 > 0)
        select type, now() - hour * interval '1 hour' - random() * interval '59 minutes' as at from day, unnest(types) type
        union all
        select type, now() - minutes * interval '1 minute' - interval '20 seconds' - random() * interval '20 seconds'
          from (values (57, 'invoice.paid'), (50, 'payment.succeeded'), (46, 'customer.updated'), (34, 'payment.succeeded'),
                       (28, 'customer.created'), (13, 'payment.succeeded'), (8, 'invoice.finalized')) last_hour (minutes, type)
        union all
        -- The hours that the days above leave out.
        select type, now() - hour * interval '1 hour' - random() * interval '59 minutes'
          from unnest(array[24, 48]) hour,
               unnest('{payment.succeeded,payment.succeeded,payment.succeeded,payment.succeeded,invoice.paid,invoice.finalized,invoice.paid,customer.updated}'::text[]) type
        order by at
    loop
        event.at := date_trunc('milliseconds', event.at);
        message_id := sample_id('msg', event.at);
        insert into message (tenant_id, id, event_type, body, accepted_at)
        values (demo, message_id, event.type, json_build_object('type', event.type, 'timestamp', event.at, 'data',
                case split_part(event.type, '.', 1)
                    when 'payment' then json_build_object('payment', floor(random() * 90000 + 10000), 'amount', round((random() * 400 + 5)::numeric, 2), 'currency', 'EUR')
                    when 'invoice' then json_build_object('invoice', floor(random() * 9000 + 1000))
                    else json_build_object('customer', floor(random() * 900 + 100)) end)::text, event.at);

        for target in
            select s.endpoint_id from subscription s where s.tenant_id = demo and s.event_type = event.type
        loop
            delivery_id := sample_id('dlv', event.at);
            signatures := case when target = warehouse then 2 else 1 end;
            -- Changed below, as soon as it is known how often it was tried.
            insert into delivery (tenant_id, id, message_id, endpoint_id, created_at, next_attempt_at)
            values (demo, delivery_id, message_id, target, event.at, event.at);
            sent := event.at + (20 + random() * 60) * interval '1 millisecond';
            tried := 0;

            if target = warehouse and event.at > broken then
                first_failure := coalesce(first_failure, sent);
                while tried < 7 and sent <= now() loop
                    tried := tried + 1;
                    insert into attempt (tenant_id, delivery_id, number, claim, sent_at, millis, status, excerpt, bytes, headers)
                    values (demo, delivery_id, tried, tried, sent, 38 + floor(random() * 18), 500, problem.excerpt, problem.bytes,
                            sample_headers(message_id, sent, case when sent < rotated then 1 else signatures end));
                    sent := sent + coalesce(waits[tried], 0) * (0.9 + random() * 0.2) * interval '1 minute';
                end loop;
                if tried = 7 then
                    update delivery set state = 'FAILED', next_attempt_at = null, done_at = sent, attempts = 7, tries = 7, claim = 7
                     where id = delivery_id;
                else
                    update delivery set state = 'RETRYING', next_attempt_at = sent, attempts = tried, tries = tried, claim = tried
                     where id = delivery_id;
                end if;
            elsif target = crm and event.at > now() - interval '1 hour' then
                -- Five requests without an answer opened the circuit. Since then there was a probe now and then.
                for tried, sent in
                    select row_number() over (order by minute), silent_since + minute * interval '1 minute' - interval '15 seconds'
                      from (values (57, -12), (57, -11), (57, -8), (46, -1), (57, 0), (46, 1), (46, 4), (46, 12), (28, 20), (28, 35)) story (event, minute)
                     where story.event = floor(extract(epoch from now() - event.at) / 60)
                loop
                    insert into attempt (tenant_id, delivery_id, number, claim, sent_at, millis, failure, excerpt, bytes, headers)
                    values (demo, delivery_id, tried, tried, sent, 15001 + floor(random() * 5), 'TIMEOUT', '', 0,
                            sample_headers(message_id, sent, signatures));
                end loop;
                if tried > 0 then
                    update delivery set state = 'RETRYING', next_attempt_at = sent + waits[tried] * interval '1 minute',
                                        attempts = tried, tries = tried, claim = tried
                     where id = delivery_id;
                end if;
            else
                if target = ledger and extract(minute from event.at) = 17 then
                    insert into attempt (tenant_id, delivery_id, number, claim, sent_at, millis, status, excerpt, bytes, headers)
                    values (demo, delivery_id, 1, 1, sent, 212, 503, 'Restarting, try again in a minute', 33,
                            sample_headers(message_id, sent, 1));
                    sent := sent + interval '58 seconds';
                    tried := 1;
                end if;
                tried := tried + 1;
                insert into attempt (tenant_id, delivery_id, number, claim, sent_at, millis, status, excerpt, bytes, headers)
                values (demo, delivery_id, tried, tried, sent, 55 + floor(random() * 90), 200, 'ok', 2,
                        sample_headers(message_id, sent, 1));
                update delivery set state = 'DELIVERED', next_attempt_at = null, done_at = sent, attempts = tried, tries = tried, claim = tried
                 where id = delivery_id;
            end if;
        end loop;
    end loop;

    -- Both have a row, because the seed has just sent something to them. The one of the CRM may still be on its way.
    insert into endpoint_health (tenant_id, endpoint_id) values (demo, crm) on conflict do nothing;
    update endpoint_health h
       set failing_since = first_failure,
           last_success_at = (select max(a.sent_at) from attempt a join delivery d on d.tenant_id = a.tenant_id and d.id = a.delivery_id
                               where d.tenant_id = demo and d.endpoint_id = warehouse and a.status = 200)
     where h.tenant_id = demo and h.endpoint_id = warehouse;
    update endpoint_health h
       set failing_since = silent_since - interval '12 minutes', silent = 10, open_since = silent_since, probes = 5,
           probe_at = silent_since + interval '50 minutes', last_attempt_at = silent_since + interval '35 minutes',
           last_status = null, last_failure = 'TIMEOUT', last_excerpt = '',
           last_success_at = (select max(a.sent_at) from attempt a join delivery d on d.tenant_id = a.tenant_id and d.id = a.delivery_id
                               where d.tenant_id = demo and d.endpoint_id = crm and a.status = 200)
     where h.tenant_id = demo and h.endpoint_id = crm;
    raise notice 'Wrote the history of three days.';
end
$$;

drop function sample_headers;
drop function sample_id;
commit;
