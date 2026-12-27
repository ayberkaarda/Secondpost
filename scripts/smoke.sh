#!/bin/sh
# Checks a running stack from the outside: an event goes in at one end and comes out at the other.
set -eu
API=${API:-http://localhost:${SECONDPOST_PORT:-8080}}
RECEIVER=${RECEIVER:-http://localhost:${SECONDPOST_RECEIVER_PORT:-8070}}
KEY=${SECONDPOST_ADMIN_KEY:-demo-admin-key-change-me-0123456789}
id=smoke-$(date +%s)
call() { # method, path, body
  curl -sS -X "$1" "$API$2" -H "Authorization: Bearer $KEY" -H 'Content-Type: application/json' \
    ${3:+--data "$3"}
}
expect() { # what, text, answer
  case "$3" in *"$2"*) echo "ok   $1" ;; *) echo "FAIL $1: $3" >&2; exit 1 ;; esac
}
state() { # message, expected state
  for _ in 1 2 3 4 5 6 7 8 9 10; do
    answer=$(call GET "/v1/messages/$1" '')
    case "$answer" in *"\"state\":\"$2\""*) break ;; esac
    sleep 1
  done
  printf '%s' "$answer"
}
name() { printf '%s' "$1" | sed 's/.*"id":"\([^"]*\)".*/\1/'; }
expect "a request without a key is refused" 401 "$(curl -s -o /dev/null -w '%{http_code}' "$API/v1/endpoints")"
call PUT "/v1/event-types/$id.good" '{"description":""}' > /dev/null
call PUT "/v1/event-types/$id.bad" '{"description":""}' > /dev/null
good=$(call POST /v1/endpoints "{\"url\":\"http://receiver:8070/hooks/$id\",\"description\":\"\",\"eventTypes\":[\"$id.good\"]}")
expect "an endpoint is created" '"id":"ep_' "$good"
secret=$(printf '%s' "$good" | sed 's/.*"secret":"\([^"]*\)".*/\1/')
curl -sS -X PUT "$RECEIVER/hooks/$id/secret" -H 'Content-Type: text/plain' --data "$secret"
expect "the endpoint refuses what is not signed" 401 "$(curl -s -o /dev/null -w '%{http_code}' -X POST \
  "$RECEIVER/hooks/$id" -H 'Webhook-Id: msg_x' -H 'Content-Type: application/json' --data '{}')"
bad=$(call POST /v1/endpoints "{\"url\":\"http://receiver:8070/hooks/$id-bad?status=500\",\"description\":\"\",\"eventTypes\":[\"$id.bad\"]}")
sent=$(call POST /v1/messages "{\"type\":\"$id.good\",\"data\":{\"order\":7}}")
expect "an event is accepted" '"deliveries":1' "$sent"
expect "it is delivered" '"state":"DELIVERED"' "$(state "$(name "$sent")" DELIVERED)"
expect "the endpoint has it, checked its signature and knows its ID" "$(name "$sent")" "$(curl -sS "$RECEIVER/received/$id")"
broken=$(call POST /v1/messages "{\"type\":\"$id.bad\",\"data\":{}}")
waiting=$(state "$(name "$broken")" RETRYING)
expect "a broken endpoint gets it again later" '"state":"RETRYING"' "$waiting"
delivery=$(printf '%s' "$waiting" | sed 's/.*"id":"\(dlv_[^"]*\)".*/\1/')
expect "the log says what it answered" 'always answers 500' "$(call GET "/v1/deliveries/$delivery" '')"
expect "the endpoint is known to fail" '"state":"FAILING"' "$(call GET "/v1/endpoints/$(name "$bad")" '')"
arrived=$(call GET "/v1/deliveries?type=$id.good" '' | sed 's/.*"id":"\(dlv_[^"]*\)".*/\1/')
expect "a delivery is replayed" '"state":"QUEUED"' "$(call POST "/v1/deliveries/$arrived/replay" '')"
call PUT "/v1/event-types/$id.inside" '{"description":""}' > /dev/null
inside=$(call POST /v1/endpoints "{\"url\":\"http://rabbitmq:15672/\",\"description\":\"\",\"eventTypes\":[\"$id.inside\"]}")
caught=$(state "$(name "$(call POST /v1/messages "{\"type\":\"$id.inside\",\"data\":{}}")")" RETRYING)
expect "nothing is sent to our own network" '"lastFailure":"FORBIDDEN_ADDRESS"' "$caught"
call DELETE "/v1/endpoints/$(name "$inside")" ''
call DELETE "/v1/endpoints/$(name "$good")" '' && call DELETE "/v1/endpoints/$(name "$bad")" ''
