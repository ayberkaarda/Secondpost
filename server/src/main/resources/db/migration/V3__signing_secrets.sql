create table signing_secret (
    tenant_id   bigint      not null,
    endpoint_id text        not null,
    id          text        not null unique check (id ~ '^sec_[0-9a-z]{26}$'),
    -- Encrypted by the service with a key that the database never sees (docs/adr/0006).
    sealed      bytea       not null,
    -- The last characters, by which people recognize it.
    hint        text        not null check (length(hint) = 4),
    created_at  timestamptz not null default now(),
    -- Null for the one that is in use. An older one signs as well until this moment.
    expires_at  timestamptz,
    primary key (tenant_id, id),
    foreign key (tenant_id, endpoint_id) references endpoint
);
create unique index signing_secret_in_use on signing_secret (tenant_id, endpoint_id) where expires_at is null;
create index signing_secret_endpoint on signing_secret (tenant_id, endpoint_id, created_at);

alter table signing_secret enable row level security;
create policy own on signing_secret for all to ${app_role} using (tenant_id = current_tenant());
create policy everybody on signing_secret for all to ${dispatch_role} using (true);
grant select, insert, update (expires_at) on signing_secret to ${app_role};
grant select on signing_secret to ${dispatch_role};
