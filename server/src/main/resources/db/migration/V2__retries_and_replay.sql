alter table delivery
    drop constraint delivery_state_check,
    drop constraint delivery_check,
    drop constraint delivery_check1,
    add constraint delivery_state check (
        state in ('QUEUED', 'SENDING', 'RETRYING', 'DELIVERED', 'FAILED', 'CANCELLED')),
    add constraint delivery_waits_or_is_done check (
        (state in ('QUEUED', 'SENDING', 'RETRYING')) = (next_attempt_at is not null)
        and (state in ('QUEUED', 'SENDING', 'RETRYING')) = (done_at is null)),
    -- Attempts by the schedule. Those that somebody asked for do not use it up.
    add column tries int not null default 0,
    -- Claims after this one are replays. Never set for a delivery that was not replayed.
    add column replay_after int;
update delivery set tries = attempts;

alter table attempt add column replay boolean not null default false;

-- The log, newest first: all of it is the primary key, and these are the filters.
create index delivery_by_state on delivery (tenant_id, state, id);
create index delivery_by_endpoint on delivery (tenant_id, endpoint_id, id);

grant update (replay_after) on delivery to ${app_role};
grant update (tries) on delivery to ${dispatch_role};
