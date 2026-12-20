---
title: Roles and the access check
description: The two roles, builder and application user, how the core checks one and the application's fixed access check the other, and how the core confirms that check for every version.
kind: concept
languages: [typescript]
related: [build/call-the-application.md, deploy/identity-provider.md, reference/application-repository.md]
---

# Roles and the access check

There are two roles, given and withdrawn by the operator in the installation's identity provider. A
**builder** (`forge-builder`) talks to the instance: asks it questions, reads its purpose and changes,
and confirms proposals and cancels changes. An **application user** (`forge-application-user`) calls
the application's operations. A person may hold either, both or neither, and a person holding neither
is refused everything. The core checks the builder role; the application checks the application-user
role, in a part of it the agent cannot edit.

| Person | The core's page and `/api` | The application |
|---|---|---|
| Builder only | Everything | `403` |
| Application user only | Signs in, sees their token and the application's address; `403` from `/api` | Every operation |
| Both | Everything | Every operation |
| Neither, or not signed in | `401`, or `403` once signed in | `401` without a token, `403` with one |

## How the core checks a builder

The core's page signs people in with the identity provider's code flow and keeps their tokens in a
session, keyed by an `HttpOnly` cookie. Every route under `/api` reads the session: no session is
`401`, a session without the builder role is `403`. Every `POST` also needs the session's CSRF value in
the `X-Forge-Csrf` header, which the page sends.

## How the application checks an application user

Every request to the application from outside carries a bearer token for a person. The **access check**
verifies it against the identity provider's public keys, issuer and audience, and admits it only with
the application-user role. The check lives in `forge/access.ts`, a protected file of the application's
repository, and every route the agent writes is built with its route builders:

```ts
import { Endpoint } from "ankka"
import { api, who } from "../forge/access.ts"

export class ItemEndpoint extends Endpoint {
  static readonly prefix = "/items"
  static readonly acl = api.acl
  static readonly routes = {
    getItem: api.get("/{id}", Item, (ep: ItemEndpoint, req) => /* ... */),
  }
}
```

`api.acl` admits the installation's gateway and the core and no other service. `api.get`, `api.post`
and the rest wrap the handler so that it runs only after the check has passed. `who()` says who is
calling, `{ subject, name, kind }`, so that what the application stores and returns can depend on the
caller: a customer's own orders, one vote per voter. The agent writes that behaviour; it does not write
the check.

## The core as a caller

The core calls the application as itself, with its own service identity, and the check admits it to
reading routes only: `get` and `sse` routes not marked `{ changes: true }`. That is how the instance can
be asked what the application holds, about anyone, without being able to change it.

On the proving copy the core may also call as a **stand-in user**, a named caller that exists only for
acceptance checks, with the header `x-forge-stand-in: <name>`. The proving copy honours it on every
route; the running application never does, so a stand-in can never act on people's data.

| Caller | Running application | Proving copy |
|---|---|---|
| A person through the gateway, valid token with the role | Every route | Refused: the proving copy is not exposed |
| The core | Reading routes | Reading routes |
| The core as a stand-in user | Refused | Every route |
| The core's probe (`x-forge-probe`) | `401` | `401` |
| Any other service | Refused | Refused |

## How the core confirms the check, version by version

The access check runs in the same process as code the agent wrote, so the core does not take it on
trust. Before a version can replace the running application:

1. **The repository's guard test passed.** A protected test, run by every workflow run, fails the
   build when an endpoint declares any ACL but `api.acl`, or has a route not made by the route
   builders. A commit that fails it has no image.
2. **The protected files are the template's.** The core compares the commit's tree with the template
   it carries, blob by blob.
3. **Every route refuses a caller with no credentials.** On the proving copy the core calls every
   route the version reports it offers, whether or not the purpose names it, as a probe with no
   token. Each must answer `401`, or `400` where the platform refused the request's body before any
   handler ran.

A version that fails any of the three fails its proving and never runs as the application. This
catches an agent that leaves a route outside the check or goes round it by mistake. It does not make
the check proof against code deliberately written to defeat it from inside the same process.

## A withdrawn role

A role withdrawn in the identity provider stops being honoured when the person's current token
expires, within five minutes: the life of one access token. The core re-reads the identity provider's
keys periodically and re-applies the application with new ones when they change.
