#!/bin/sh
# Fills the demo tenant through the public API. Harmless to run again, also after a run that was interrupted.
set -eu
if [ -z "$KEY" ]; then
  echo "The key of the tenant is random, so there is no sample data."
  exit 0
fi
call() { # method, path, body, idempotency key
  curl -sS --fail-with-body -X "$1" "$API$2" -H "Authorization: Bearer $KEY" -H 'Content-Type: application/json' \
    ${4:+-H "Idempotency-Key: $4"} --data "$3"
}
behave() { # endpoint of the receiver, status, delay, answer
  curl -sS --fail-with-body -X PUT "$RECEIVER/hooks/$1/answer?status=$2&delay=$3" -H 'Content-Type: text/plain' --data "$4"
}
# The receiver forgets this when it restarts. To repair the warehouse: PUT /hooks/warehouse/answer?status=200
behave warehouse 500 0 '{"status":500,
"error":"Internal Server Error",
"message":"ERROR: column \"currency\" of relation \"payments\" does not exist",
"path":"/hooks/warehouse",
"trace":"org.example.warehouse.PersistenceException: could not insert payment
  at org.example.warehouse.PaymentStore.insert(PaymentStore.java:88)
  at org.example.warehouse.InboundHandler.accept(InboundHandler.java:41)
  at org.example.warehouse.InboundController.receive(InboundController.java:27)
  at org.example.warehouse.web.Dispatcher.dispatch(Dispatcher.java:112)
  at org.example.warehouse.web.Server.serve(Server.java:63)"}'
behave crm 200 20000 ok
for type in customer.created customer.updated invoice.finalized invoice.paid payment.succeeded; do
  call PUT "/v1/event-types/$type" '{"description": ""}' > /dev/null
done
secret() { sed 's/.*"secret":"\([^"]*\)".*/\1/'; }
get() { curl -sS --fail-with-body "$API$1" -H "Authorization: Bearer $KEY"; }
id_of() { # host
  get /v1/endpoints |
    sed 's/{"id":/\n&/g' | sed -n "s|^{\"id\":\"\(ep_[^\"]*\)\",\"url\":\"http://$1:.*|\1|p"
}
endpoint() { # name, host, description, event types
  [ -z "$(id_of "$2")" ] || return 0
  created=$(call POST /v1/endpoints "{\"url\": \"http://$2:8070/hooks/$1\", \"description\": \"$3\", \"eventTypes\": [$4]}")
  # From now on this endpoint refuses what is not signed.
  curl -sS --fail-with-body -X PUT "$RECEIVER/hooks/$1/secret" -H 'Content-Type: text/plain' \
    --data "$(printf '%s' "$created" | secret)"
}
endpoint warehouse warehouse.test 'Stock and shipping' '"payment.succeeded"'
endpoint crm crm.example.com 'Customer care' '"customer.created", "customer.updated", "invoice.finalized", "invoice.paid"'
endpoint ledger ledger.example.com 'Bookkeeping' '"invoice.finalized", "invoice.paid", "payment.succeeded"'
warehouse=$(id_of warehouse.test)
# The last thing that this script does, so everything else is there as well.
case "$(get "/v1/deliveries?endpoint=$warehouse&limit=1")" in *'"id":"dlv_'*)
  echo "The sample data is already there."
  exit 0
  ;;
esac
# In the middle of a rotation: the receiver still knows the old secret only.
case "$(get "/v1/endpoints/$warehouse/secrets")" in *'"expiresAt":"'*) ;; *)
  call POST "/v1/endpoints/$warehouse/secrets/rotate" '{"overlapHours": 48}' > /dev/null
  ;;
esac
call POST /v1/messages '{"type": "customer.updated", "data": {"customer": 512}}' seed-1 > /dev/null
call POST /v1/messages '{"type": "payment.succeeded", "data": {"payment": 40718, "amount": 12.50, "currency": "EUR"}}' \
  seed-2 > /dev/null
echo "Sent 2 sample events."
