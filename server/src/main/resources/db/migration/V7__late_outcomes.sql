-- The broker can bring a job twice. Both requests are attempts, and one of them may have succeeded.
-- The same outcome that arrives twice still is one attempt.
alter table attempt drop constraint attempt_tenant_id_delivery_id_claim_key;
alter table attempt add unique (tenant_id, delivery_id, claim, sent_at);

-- What was known when somebody last asked for a replay. An outcome of these claims does not answer it.
alter table delivery add column open_after int not null default 0;
grant update (open_after) on delivery to ${app_role};

create index endpoint_health_failing on endpoint_health (failing_since) where failing_since is not null;
