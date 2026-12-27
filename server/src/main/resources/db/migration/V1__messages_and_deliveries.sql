-- The tenant that this transaction works for, or null. Rows of tenants are only visible under their name (docs/adr/0004).
create function current_tenant() returns bigint
    language sql stable as
$$
select nullif(current_setting('secondpost.tenant', true), '')::bigint
$$;

create table tenant (
    id         bigint generated always as identity primary key,
    name       text        not null unique check (length(name) between 1 and 100),
    created_at timestamptz not null default now()
);

create table api_key (
    id         text primary key check (id ~ '^key_[0-9a-f]{16}$'),
    tenant_id  bigint      not null references tenant,
    name       text        not null check (length(name) between 1 and 100),
    role       text        not null check (role in ('READER', 'SENDER', 'ADMIN')),
    hash       bytea       not null unique check (length(hash) = 32),
    created_at timestamptz not null default now(),
    revoked_at timestamptz
);
create index api_key_tenant on api_key (tenant_id) where revoked_at is null;

create table event_type (
    tenant_id   bigint      not null references tenant,
    name        text        not null check (name ~ '^[a-z0-9_-]+(\.[a-z0-9_-]+)*$' and length(name) <= 100),
    description text        not null check (length(description) <= 500),
    created_at  timestamptz not null default now(),
    primary key (tenant_id, name)
);

create table endpoint (
    tenant_id   bigint      not null references tenant,
    id          text        not null unique check (id ~ '^ep_[0-9a-z]{26}$'),
    url         text        not null check (length(url) <= 2000),
    description text        not null check (length(description) <= 500),
    created_at  timestamptz not null default now(),
    -- Kept, because the delivery log names it.
    deleted_at  timestamptz,
    primary key (tenant_id, id)
);

create table subscription (
    tenant_id   bigint not null,
    event_type  text   not null,
    endpoint_id text   not null,
    primary key (tenant_id, event_type, endpoint_id),
    foreign key (tenant_id, event_type) references event_type,
    foreign key (tenant_id, endpoint_id) references endpoint
);
create index subscription_endpoint on subscription (tenant_id, endpoint_id);

create table message (
    tenant_id       bigint      not null,
    id              text        not null unique check (id ~ '^msg_[0-9a-z]{26}$'),
    event_type      text        not null,
    -- The exact text that every attempt sends.
    body            text        not null,
    accepted_at     timestamptz not null,
    idempotency_key text check (length(idempotency_key) between 1 and 200),
    -- Tells the same request from another one that uses the same key.
    fingerprint     bytea check (length(fingerprint) = 32),
    primary key (tenant_id, id),
    foreign key (tenant_id, event_type) references event_type,
    check ((idempotency_key is null) = (fingerprint is null))
);
create unique index message_once on message (tenant_id, idempotency_key) where idempotency_key is not null;

create table delivery (
    tenant_id       bigint      not null,
    id              text        not null unique check (id ~ '^dlv_[0-9a-z]{26}$'),
    message_id      text        not null,
    endpoint_id     text        not null,
    state           text        not null default 'QUEUED'
        check (state in ('QUEUED', 'SENDING', 'DELIVERED', 'FAILED', 'CANCELLED')),
    created_at      timestamptz not null,
    -- While it is with a carrier, the end of the lease: from then on it may be handed over again (docs/adr/0001).
    next_attempt_at timestamptz,
    -- Counts how often it was handed over. Attempts are fewer if some never came to anything.
    claim           int         not null default 0,
    attempts        int         not null default 0,
    done_at         timestamptz,
    primary key (tenant_id, id),
    unique (tenant_id, message_id, endpoint_id),
    foreign key (tenant_id, message_id) references message,
    foreign key (tenant_id, endpoint_id) references endpoint,
    check ((state in ('QUEUED', 'SENDING')) = (next_attempt_at is not null)),
    check ((state in ('QUEUED', 'SENDING')) = (done_at is null))
);
create index delivery_due on delivery (next_attempt_at) where next_attempt_at is not null;
create index delivery_open on delivery (tenant_id, endpoint_id) where next_attempt_at is not null;

create table attempt (
    tenant_id   bigint      not null,
    delivery_id text        not null,
    number      int         not null check (number > 0),
    claim       int         not null,
    sent_at     timestamptz not null,
    millis      bigint      not null check (millis >= 0),
    status      int check (status between 100 and 999),
    failure     text,
    excerpt     text        not null check (length(excerpt) <= 1024),
    bytes       bigint      not null,
    primary key (tenant_id, delivery_id, number),
    -- An outcome that arrives twice is one attempt.
    unique (tenant_id, delivery_id, claim),
    foreign key (tenant_id, delivery_id) references delivery,
    check (status is not null or failure is not null)
);

-- Before a key is known, nobody can say which tenant it is. Whoever has the secret may know.
create function key_with_hash(wanted bytea) returns table (tenant_id bigint, id text, role text)
    language sql stable security definer set search_path = pg_catalog, public as
$$
select k.tenant_id, k.id, k.role from public.api_key k where k.hash = wanted and k.revoked_at is null
$$;
revoke execute on function key_with_hash(bytea) from public;
grant execute on function key_with_hash(bytea) to ${app_role};

alter table tenant enable row level security;
create policy own on tenant for all to ${app_role} using (id = current_tenant());
do
$$
declare
    name text;
begin
    foreach name in array array ['api_key', 'event_type', 'endpoint', 'subscription', 'message', 'delivery', 'attempt'] loop
        execute format('alter table %I enable row level security', name);
        execute format('create policy own on %I for all to ${app_role} using (tenant_id = current_tenant())', name);
    end loop;
    -- The schedule works for all tenants.
    foreach name in array array ['endpoint', 'message', 'delivery', 'attempt'] loop
        execute format('create policy everybody on %I for all to ${dispatch_role} using (true)', name);
    end loop;
end
$$;

grant select on tenant to ${app_role};
grant select, insert, update (revoked_at) on api_key to ${app_role};
grant select, insert, update (description) on event_type to ${app_role};
grant select, insert, update (url, description, deleted_at) on endpoint to ${app_role};
grant select, insert, delete on subscription to ${app_role};
grant select, insert on message to ${app_role};
grant select, insert, update (state, next_attempt_at, done_at) on delivery to ${app_role};
grant select on attempt to ${app_role};

grant select on endpoint, message to ${dispatch_role};
grant select, update (state, next_attempt_at, claim, attempts, done_at) on delivery to ${dispatch_role};
grant select, insert on attempt to ${dispatch_role};
