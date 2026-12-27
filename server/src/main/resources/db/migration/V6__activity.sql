-- What a tenant sent in the last day.
create index delivery_by_time on delivery (tenant_id, created_at);
