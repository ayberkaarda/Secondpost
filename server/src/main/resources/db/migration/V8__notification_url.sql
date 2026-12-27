-- Where the endpoint led when it happened. Somebody may have changed its address since.
alter table notification add column url text;
update notification n set url = e.url from endpoint e where e.tenant_id = n.tenant_id and e.id = n.endpoint_id;
alter table notification alter column url set not null;
