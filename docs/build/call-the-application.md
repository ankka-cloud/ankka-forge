---
title: Call the application
description: Get a token from the core's page and call an instance's application at its own address, and what each refusal means.
kind: guide
related: [concepts/roles-and-access.md, reference/purpose.md]
---

# Call the application

The application is an HTTP API at its own address, `https://application-<project>.<base domain>`.
Every request carries a bearer token for a person holding the application-user role. There is no page:
the operations are the ones in the instance's purpose, which a builder can read on the core's page and
which the repository's `PURPOSE.md` lists.

## Get a token

Sign in at the core's address. Under **Your token**, press **Copy my token**. A person who holds only the
application-user role sees just this, and the application's address.

The token is an access token from the installation's identity provider and lasts five minutes. Copy a
fresh one when calls start answering `401`. The same token is at `GET /auth/token` on the core, for a
script running in a browser session:

```json
{ "accessToken": "eyJ…", "expiresAt": "2026-10-01T18:40:00Z", "application": "https://application-forge.ankka.cloud" }
```

## Call it

```bash
TOKEN=<pasted>
APP=https://application-<project>.<base domain>
curl -X POST -H "Authorization: Bearer $TOKEN" -H 'content-type: application/json' \
  -d '{"quantity":5}' "$APP/items/widget/stock"
curl -H "Authorization: Bearer $TOKEN" "$APP/items/widget"
curl -H "Authorization: Bearer $TOKEN" "$APP/low-stock/10"
```

```text
{"id":"widget","stock":5}
[{"id":"widget","stock":5}]
```

What the application stores and returns can depend on who is calling: a customer's own orders, for
example. The caller is the token's subject.

## Refusals

| Status | Means |
|---|---|
| `401` | No token, or one that does not verify, has expired or is for another audience |
| `403` | A valid token for a person without the application-user role |
| `400`, `404`, `409`… | The application's own answers, as the purpose describes |

The application answers whether or not the core is running.
