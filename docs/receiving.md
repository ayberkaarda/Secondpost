# Receiving messages

What the owner of an endpoint has to know.

## The request

```http
POST /webhooks HTTP/1.1
Content-Type: application/json
Webhook-Id: msg_01mavgvcvxehfk7sg2kkts4yek
Webhook-Timestamp: 1798365600
Webhook-Signature: v1,8cXai9FKUAESzTOlgWEB4K2Znx5Iz4NmOYpfsIij0c8=

{"type":"invoice.paid","timestamp":"2026-12-27T10:00:00Z","data":{"invoice":7}}
```

The signature in this example was made with the secret `whsec_AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=`, so you can test your program with it. Its clock has to be at that time.

## What to do

1. **Check the signature** on the bytes of the body, before anything parses them. It is the HMAC-SHA256 of `<id>.<timestamp>.<body>` in Base64. The key is the part of the secret after `whsec_`, decoded from Base64.
2. **Look at every signature in the header.** They have a space between them. While a secret is being changed there are two, and one match is enough.
3. **Refuse a timestamp that is more than five minutes away** from your clock. Otherwise a recorded request works forever.
4. **Skip a message ID that you have handled,** and answer 2xx. A message can come twice, and a replay keeps its ID.
5. **Answer with 2xx within 15 seconds.** Do long work afterwards. Everything else counts as a failure, also a redirect, and the message comes again.

[WebhookVerifier.java](../receiver/src/main/java/dev/secondpost/receiver/WebhookVerifier.java) does the first three steps with nothing but the JDK and can be copied. The libraries of [Standard Webhooks](https://www.standardwebhooks.com) work as well.

## Changing the secret

`POST /v1/endpoints/{id}/secrets/rotate` with `{"overlapHours": 24}` answers with a new secret. For 24 hours both sign, so change it in your program during that time. If somebody else has seen the old one, use an overlap of 0.
