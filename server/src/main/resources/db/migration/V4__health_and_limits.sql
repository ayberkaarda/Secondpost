alter table endpoint add column disabled_at timestamptz;

-- What domain.Health needs, and the last answer for people. No row means that nothing was sent yet.
create table endpoint_health (
    tenant_id       bigint not null,
    endpoint_id     text   not null,
    failing_since   timestamptz,
    silent          int    not null default 0,
    open_since      timestamptz,
    probe_at        timestamptz,
    probes          int    not null default 0,
    last_success_at timestamptz,
    last_attempt_at timestamptz,
    last_status     int,
    last_failure    text,
    last_excerpt    text,
    primary key (tenant_id, endpoint_id),
    foreign key (tenant_id, endpoint_id) references endpoint,
    check ((open_since is null) = (probe_at is null))
) with (fillfactor = 70);

create table notification (
    tenant_id   bigint      not null,
    id          text        not null check (id ~ '^ntf_[0-9a-z]{26}$'),
    kind        text        not null check (kind in ('ENDPOINT_DISABLED')),
    endpoint_id text        not null,
    created_at  timestamptz not null,
    primary key (tenant_id, id),
    foreign key (tenant_id, endpoint_id) references endpoint
);

alter table attempt add column headers jsonb not null default '{}';

-- The schedule asks each endpoint for its oldest deliveries, instead of everybody for the oldest of all.
drop index delivery_due;
create index delivery_due on delivery (endpoint_id, next_attempt_at) where next_attempt_at is not null;
create index delivery_sending on delivery (endpoint_id, next_attempt_at) where state = 'SENDING';

do
$$
declare
    name text;
begin
    foreach name in array array ['endpoint_health', 'notification'] loop
        execute format('alter table %I enable row level security', name);
        execute format('create policy own on %I for all to ${app_role} using (tenant_id = current_tenant())', name);
        execute format('create policy everybody on %I for all to ${dispatch_role} using (true)', name);
    end loop;
    foreach name in array array ['event_type', 'subscription'] loop
        execute format('create policy everybody on %I for select to ${dispatch_role} using (true)', name);
    end loop;
end
$$;

grant update (disabled_at) on endpoint to ${app_role}, ${dispatch_role};
grant select, delete on endpoint_health to ${app_role};
grant select on notification to ${app_role};
grant select, insert, update on endpoint_health to ${dispatch_role};
-- A notification is also sent as a message, to those who want it.
grant select, insert on notification to ${dispatch_role};
grant select on event_type, subscription to ${dispatch_role};
grant insert on message, delivery to ${dispatch_role};
