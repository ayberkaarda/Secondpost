#!/bin/sh
# How long a healthy endpoint waits while another one hangs and a third one answers 500. Every event goes to all three.
# Three runs: all healthy; two of them in trouble; the same with the protection switched off. Writes load/isolation.csv.
set -eu
cd "$(dirname "$0")/.."
export COMPOSE_PROJECT_NAME=secondpost-load
export SECONDPOST_PORT="${SECONDPOST_PORT:-18090}" SECONDPOST_RECEIVER_PORT="${SECONDPOST_RECEIVER_PORT:-18091}"
KEY=${SECONDPOST_ADMIN_KEY:-demo-admin-key-change-me-0123456789}
RATE=${RATE:-200}
SECONDS_EACH=${SECONDS_EACH:-40}
compose() { docker compose --progress quiet -f docker-compose.yml -f load/compose.yml "$@"; }
sql() { compose exec -T postgres psql -U postgres -d secondpost -qAt -F, -c "$1"; }
call() { curl -fsS -X "$1" "http://localhost:$SECONDPOST_PORT$2" -H "Authorization: Bearer $KEY" -H 'Content-Type: application/json' --data "$3"; }
trap 'compose --profile load down -v >/dev/null 2>&1' EXIT
compose build --quiet migrate carrier receiver
echo "run,second,p50,p99,arrived" >load/isolation.csv

run() { # name, query of the hanging endpoint, query of the broken endpoint
  compose --profile load down -v >/dev/null 2>&1
  compose up -d --wait server carrier receiver
  # The first seconds of a JVM are about the JVM.
  events() { compose run --rm -T -e RUN="$1" -e TYPE="$2" -e RATE="$RATE" -e DURATION="$3" k6 run -q /load/events.js 2>>load/errors.log; }
  endpoint() { call POST /v1/endpoints "{\"url\":\"http://receiver:8070/hooks/$1\",\"description\":\"\",\"eventTypes\":[\"$2\"]}" >/dev/null; }
  for type in warm load; do call PUT "/v1/event-types/$type" '{"description":""}' >/dev/null; done
  endpoint warm warm
  events warm warm 15s >/dev/null
  endpoint healthy load
  endpoint "hanging$2" load
  endpoint "broken$3" load
  printf '%s: ' "$1"
  events load load "${SECONDS_EACH}s"
  # In the run without protection the last ones are late.
  for _ in $(seq 60); do
    [ "$(sql "select count(*) from delivery d join endpoint e on e.id = d.endpoint_id where e.url like '%healthy' and d.next_attempt_at is not null")" = 0 ] && break
    sleep 2
  done
  # From accepting the event until the answer of the healthy endpoint was there, by the second of accepting.
  took="select extract(epoch from a.sent_at - d.created_at) * 1000 + a.millis as took,
    floor(extract(epoch from d.created_at - min(d.created_at) over ())) as second
    from delivery d join endpoint e on e.id = d.endpoint_id
    join attempt a on a.delivery_id = d.id and a.number = 1 where e.url like '%healthy'"
  p() { echo "round(percentile_cont($1) within group (order by took))"; }
  sql "select '$1', second, $(p 0.5), $(p 0.99), count(*) from ($took) t group by second order by second" >>load/isolation.csv
  sql "select '  p50 ' || $(p 0.5) || ', p95 ' || $(p 0.95) || ', p99 ' || $(p 0.99) || ', max ' || round(max(took)) || ' ms, ' || count(*) || ' deliveries' from ($took) t"
}
run "all healthy" "" ""
run "two in trouble" "?delay=20000" "?status=500"
export PER_ENDPOINT=1000000 PER_TENANT=1000000 BREAK_AFTER=1000000
run "without protection" "?delay=20000" "?status=500"
