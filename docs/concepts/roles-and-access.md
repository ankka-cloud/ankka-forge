---
title: Roles and the access check
description: The two roles, builder and application user, how the core checks one, how the platform and the application's fixed access check decide the other, and how the core confirms that for every version.
kind: concept
languages: [rust]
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

## An actor, for a builder who is present

A program can act for a builder without the page: an assistant in a meeting that confirms a proposal when
the builder says yes. It is called an **actor**. It carries the builder's own token, which the identity
provider issued to that program and which says so, and the core admits it only if the operator listed it
in `FORGE_ACTORS`. By default none is listed.

An actor is never a builder. It holds no role and is given nothing by the core: it can do what the person
whose token it carries can do, for as long as the token holds, and sees that person's conversations and
no one else's. A token that is refused is not rescued by a session on the same call.

What it does is recorded as the person's, made through the actor. A confirmed or discarded proposal, a
change, its cancellation and a question each name the person, the actor, and the actor's reference to the
words the person used. An actor cannot confirm a proposal without a reference. The actor's name is read
from the token, so a program cannot claim to be another.

## An acting service, under a builder's leave

A service of the same ankka installation can read the core for a builder who is not there: an assistant
that reports how a change went after the meeting has ended. It is called an **acting service**, and it
calls under a **leave**: what a person gives one service, at the platform, so that it may read as them for
a while. The person can end a leave at any time.

An acting service never holds the builder's own token. The platform gives it a short-lived **leave token**
that names the person and the service, and checks, on every call, that the service it names is the one
calling. So a leave token is worth nothing to any other program, and nothing at the core's public address.
The core admits it only if the operator listed the service in `FORGE_ACTING_SERVICES`. By default none is.

A leave only reads. It opens what the person can read, their conversations and no one else's, and refuses
everything that changes something: confirming or discarding a proposal, cancelling a change, beginning a
conversation, asking in one. An actor and an acting service are listed apart, and neither list admits the
other.

A leave token says nothing about roles, so the core asks the identity provider whether the person may sign
in and holds the builder role, and uses the answer for a minute. When it cannot ask, it refuses the leave:
an older answer never stands in for a new one. The page and actors do not depend on this.

## How the application checks an application user

Every request to the application from outside carries a bearer token for a person. The platform
verifies it, beside the application and before the application is asked: its signature against the
identity provider's public keys, its issuer, its audience and its expiry. A request with no token, or
with one that does not verify, is answered `401` there and reaches no code the agent wrote.

The **access check** then decides whether the person the platform named may call: only through the
installation's gateway, only on the running application, and only with the application-user role. The
check lives in `forge`, a protected crate of the application's repository, and it is the only way the
application can have a route. The agent describes an API to that crate and never writes a platform
endpoint itself:

```rust
use ankka::prelude::*;
use forge::{Api, Routes};

pub struct ItemApi;

impl ItemApi {
    async fn get(request: &Request) -> Result<Item, HttpProblem> {
        Ok(request.client().invoke(ItemEntity, request.path("itemId"), "get", ()).await?)
    }
}

impl Api for ItemApi {
    const ID: &'static str = "ItemApi";
    const PREFIX: &'static str = "/items";

    fn routes() -> Routes<ItemApi> {
        Routes::new().get("/{itemId}", ItemApi::get)
    }
}
```

`forge` turns each API into the platform's endpoints, with the rule that asks for a verified token on
every route, and runs each handler only after the check has passed. `forge::who(request)` says who is
calling, with a subject, a name and a kind, so that what the application stores and returns can depend
on the caller: a customer's own orders, one vote per voter. The agent writes that behaviour; it does
not write the check, and it has no way to register a route outside it.

## The core as a caller

The core has no person's token, so it does not call a route at its own path. `forge` serves every
route a second time, by the same handler, under `/_forge/call`, and the platform opens that path to
the core's service identity and to nothing else. There the check admits the core to reading routes
only: `get` and `sse` routes not followed by `.changes()`. That is how the instance can be asked what
the application holds, about anyone, without being able to change it.

On the proving copy the core may also call as a **stand-in user**, a named caller that exists only for
acceptance checks, with the header `x-forge-stand-in: <name>`. The proving copy honours it on every
route; the running application never does, so a stand-in can never act on people's data.

| Caller | Running application | Proving copy |
|---|---|---|
| A person through the gateway, verified token with the role | Every route | Refused: the proving copy is not exposed |
| Anyone at a route's own path with no verified token | `401`, from the platform | `401`, from the platform |
| The core, under `/_forge/call` | Reading routes | Reading routes |
| The core as a stand-in user, under `/_forge/call` | Refused | Every route |
| Any other service | Refused | Refused |

## How the core confirms the check, version by version

The access check runs in the same process as code the agent wrote, so the core does not take it on
trust. Before a version can replace the running application:

1. **The repository's guard test passed.** A protected test, run by every workflow run, builds the
   service without starting it and fails when any endpoint or route carries a rule other than the
   ones `forge` gives, when the service has an MCP endpoint, or when a topic was not named by
   `forge::topic`. A commit that fails it has no image.
2. **The protected files are the template's.** The core compares the commit's tree with the template
   it carries, blob by blob. The `forge` crate, the entry point, the dependency list and the workflow
   are among them.
3. **Every route refuses a caller with no credentials.** On the proving copy the core calls every
   route the version reports it offers, whether or not the purpose names it, at the route's own path
   and with no token. Each must answer `401`.

A version that fails any of the three fails its proving and never runs as the application. This
catches an agent that leaves a route outside the check or goes round it by mistake. The application
may not use `unsafe` code, and the build refuses it. None of this makes the check proof against code
deliberately written to defeat it from inside the same process.

## A withdrawn role

A role withdrawn in the identity provider stops being honoured when the person's current token
expires, within five minutes: the life of one access token. Under a leave, a new call is refused within a
minute of the withdrawal; a change's stream already open lasts until its leave token expires, at most five
minutes from when the token was issued. When the identity provider changes its
keys, the platform beside the application fetches the new ones the first time a token needs them.
