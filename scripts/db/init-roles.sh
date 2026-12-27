#!/bin/sh
# Runs once on an empty data volume. Creates the owner of the schema (migrations) and the two roles of the service.
set -eu
psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" \
  -v owner_password="$SECONDPOST_DB_OWNER_PASSWORD" -v app_password="$SECONDPOST_DB_APP_PASSWORD" \
  -v dispatch_password="$SECONDPOST_DB_DISPATCH_PASSWORD" -v db="$POSTGRES_DB" <<'SQL'
create role secondpost_owner login password :'owner_password';
create role secondpost_app login password :'app_password';
create role secondpost_dispatch login password :'dispatch_password';
revoke all on database :"db" from public;
grant connect on database :"db" to secondpost_owner, secondpost_app, secondpost_dispatch;
alter schema public owner to secondpost_owner;
revoke create on schema public from public;
grant usage on schema public to secondpost_app, secondpost_dispatch;
SQL
