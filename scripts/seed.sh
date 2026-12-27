#!/bin/sh
# Fills the demo tenant through the public API. Harmless to run again.
set -eu
call() { # method, path, body, idempotency key
  curl -sS --fail-with-body -X "$1" "$API$2" -H "Authorization: Bearer $KEY" -H 'Content-Type: application/json' \
    ${4:+-H "Idempotency-Key: $4"} --data "$3"
}
if curl -sS "$API/v1/endpoints" -H "Authorization: Bearer $KEY" | grep -q "$RECEIVER"; then
  echo "The sample data is already there."
  exit 0
fi
for type in payment.succeeded payment.failed invoice.created; do
  call PUT "/v1/event-types/$type" '{"description": ""}' > /dev/null
done
endpoint() { # address, description, event types
  secret=$(call POST /v1/endpoints "{\"url\": \"$RECEIVER/hooks/$1\", \"description\": \"$2\", \"eventTypes\": [$3]}" \
    | sed 's/.*"secret":"\([^"]*\)".*/\1/')
  # From now on this endpoint refuses what is not signed.
  curl -sS --fail-with-body -X PUT "$RECEIVER/hooks/${1%%\?*}/secret" -H 'Content-Type: text/plain' --data "$secret"
}
endpoint ledger 'Takes everything' '"payment.succeeded", "payment.failed", "invoice.created"'
endpoint 'crm?delay=1500' 'Is slow' '"invoice.created"'
endpoint 'warehouse?status=500' 'Is broken' '"payment.succeeded"'
i=1
while [ $i -le 20 ]; do
  call POST /v1/messages "{\"type\": \"payment.succeeded\", \"data\": {\"payment\": $i, \"amount\": 12.50}}" "seed-p-$i" > /dev/null
  call POST /v1/messages "{\"type\": \"invoice.created\", \"data\": {\"invoice\": $i}}" "seed-i-$i" > /dev/null
  i=$((i + 1))
done
echo "Sent 40 sample events."
