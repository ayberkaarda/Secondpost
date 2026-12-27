#!/bin/sh
# Sends events while everything is killed or stopped in turn. Then compares what the company was told with what the
# endpoint got. The endpoint needs 100 ms, so that something is always under way. Starts and removes a stack of its own,
# and takes about two minutes after the images are built.
set -eu
cd "$(dirname "$0")/.."
export COMPOSE_PROJECT_NAME=secondpost-load RETRIES=2s,2s,2s,4s,4s,8s
export SECONDPOST_PORT="${SECONDPOST_PORT:-18090}" SECONDPOST_RECEIVER_PORT="${SECONDPOST_RECEIVER_PORT:-18091}"
KEY=${SECONDPOST_ADMIN_KEY:-demo-admin-key-change-me-0123456789}
compose() { docker compose --progress quiet -f docker-compose.yml -f load/compose.yml "$@"; }
sql() { compose exec -T postgres psql -U postgres -d secondpost -qAtc "$1"; }
call() { curl -fsS -X "$1" "http://localhost:$SECONDPOST_PORT$2" -H "Authorization: Bearer $KEY" -H 'Content-Type: application/json' --data "$3"; }
OUT=$(mktemp)
trap 'rm -f "$OUT"; compose --profile load down -v >/dev/null 2>&1' EXIT
compose up -d --build --wait server receiver
compose up -d --wait --scale carrier=2 carrier
call PUT /v1/event-types/load.event '{"description":""}' >/dev/null
call POST /v1/endpoints '{"url":"http://receiver:8070/hooks/load?delay=100","description":"","eventTypes":["load.event"]}' >/dev/null

compose run --rm -T -e RUN="$(date +%s)" -e TYPE=load.event -e RATE="${RATE:-50}" -e DURATION="${DURATION:-75s}" \
  k6 run -q /load/events.js >"$OUT" 2>load/errors.log &
company=$!
hit() { # what, how, how long
  # Killing something idle proves nothing, so first the work must be flowing.
  for _ in $(seq 60); do
    under_way=$(sql "select count(*) from delivery where state = 'SENDING' and next_attempt_at > now()" 2>/dev/null || echo 0)
    [ "$under_way" -ge 3 ] && break
    sleep 1
  done
  [ "$under_way" -ge 3 ] || { echo "FAIL nothing was under way before the $1 was hit" >&2; exit 1; }
  # A kill is not a request to stop: the process is gone in the middle of whatever it does.
  compose "$2" "$1" >/dev/null 2>&1
  echo "$1: $2, with $under_way deliveries under way"
  sleep "$3"
  if [ "$1" = carrier ]; then compose up -d --scale carrier=2 --no-recreate carrier; else compose up -d --no-recreate "$1"; fi >/dev/null 2>&1
  compose start "$1" >/dev/null 2>&1
}
sleep 5
hit carrier kill 1
sleep 3
hit server kill 1
sleep 3
hit rabbitmq kill 3
sleep 3
hit redis stop 2
hit postgres kill 2
wait "$company" || true
cat "$OUT"
told=$(sed -n 's/^accepted=\([0-9]*\).*/\1/p' "$OUT")
[ "${told:-0}" -gt 0 ] || { echo "FAIL no event was accepted" >&2; tail -5 load/errors.log >&2; exit 1; }

echo "Waiting until nothing is left to do"
left=1
for _ in $(seq 60); do
  left=$(sql "select count(*) from delivery where next_attempt_at is not null" 2>/dev/null || echo unknown)
  [ "$left" = 0 ] && break
  sleep 2
done
stored=$(sql "select count(*) from message")
delivered=$(sql "select count(*) from delivery where state = 'DELIVERED'")
got=$(curl -fsS "http://localhost:$SECONDPOST_RECEIVER_PORT/received/load" | grep -o 'msg_[0-9a-z]*' | sort)
arrivals=$(printf '%s\n' "$got" | wc -l | tr -d ' ')
distinct=$(printf '%s\n' "$got" | uniq | wc -l | tr -d ' ')
# If the company gave up before it had an answer, more is stored than it knows of. Never less.
echo "accepted $told, stored $stored, delivered $delivered, arrivals $arrivals, of them different $distinct, unfinished $left"
[ "$left" = 0 ] && [ "$stored" -ge "$told" ] && [ "$delivered" = "$stored" ] && [ "$distinct" = "$stored" ] \
  || { echo "FAIL the numbers differ" >&2; exit 1; }
echo "ok   every accepted event arrived"
