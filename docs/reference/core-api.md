---
title: The core's HTTP API
description: Every route the core serves — the page, sign-in, and the JSON routes for the instance, conversations, proposals and changes, and a change's steps as a stream — with who may call each and what it answers.
kind: reference
related: [concepts/roles-and-access.md, build/follow-a-change.md, reference/purpose.md]
---

# The core's HTTP API

The core serves its page, sign-in, and the JSON routes under `/api`, all at its own address. Three kinds
of client call those routes: the page, with a signed-in session; an **actor**, a program that calls for a
builder with that builder's token; and an **acting service**, a service of the same ankka installation
that reads for a builder under a **leave** the builder gave it.

## Who may call what

| Routes | Needs |
|---|---|
| `GET /`, `GET /assets/{file}`, `GET /auth/sign-in`, `GET /auth/callback`, `POST /auth/sign-out` | Nothing |
| `GET /auth/me`, `GET /auth/token` | A session |
| `/api/*` | A session whose person holds the builder role, or a bearer token of such a person issued to a listed actor. A `GET` also: a leave such a person gave a listed acting service |

- No session on `/api/*`: `401`. A session without the builder role: `403`. The page turns `401` into a
  redirect to sign in.
- On a session, every `POST` under `/api` needs the header `X-Forge-Csrf` with the value `GET /auth/me`
  returned.
- The session is a cookie, `HttpOnly`, `Secure`, `SameSite=Lax`, holding a random id.

### With a token

A call to `/api` with an `Authorization` header is decided by its token alone; a session cookie beside it
is not read. The token is an access token of the instance's identity provider, with the core's client
(`FORGE_OIDC_CLIENT`) in `aud`, the builder role in `realm_access.roles`, and in `azp` the client it was
issued to, which is the actor and must be listed in `FORGE_ACTORS`. No CSRF value is needed. What it
opens is the person's: their conversations, and no other builder's.

| Case | Answer |
|---|---|
| Expired | `401`, `the token has expired` |
| The core's client is not in `aud` | `401`, `the token is not for this instance` |
| Malformed, from another issuer, wrongly signed, or a scheme other than `Bearer` | `401`, `the token was refused` |
| The identity provider's keys cannot be fetched | `401`, `the token could not be checked` |
| No `azp` | `403`, `the token names no actor` |
| `azp` is not in `FORGE_ACTORS` | `403`, `this instance does not admit the actor <azp>` |
| The person does not hold the builder role | `403`, `you do not have the builder role` |

The core keeps no token it is called with. `/auth/*` takes none.

### Under a leave

An acting service sends the leave token the platform gave it as `Authorization: Bearer`, straight to the
core by its service name, never through the core's public address. The platform checks the token and that
the service it names is the one calling, before the core's own code runs. Nothing else on such a call is
read. It opens every `GET` under `/api`, as the person who gave the leave: their conversations, and no
other builder's. It opens no `POST`, and neither `/auth/*` nor the page.

The core admits it when the service is in `FORGE_ACTING_SERVICES`, the leave was given by a person of the
instance's own identity provider, and that provider says the person may sign in and holds the builder
role. The core asks at most once a minute for each person.

| Case | Answer |
|---|---|
| No leave token, or one that is malformed, expired, not the platform's, or sent by another service than it names | `401`, `authentication required` |
| Sent through the core's public address | `401`, `the token was refused` |
| Following a change within a minute after the leave token expired | `401`, `the token has expired` |
| Any route that is not a `GET` | `403`, `the leave is read only` |
| The leave allows something other than reading | `403`, `this service does not know what a leave that allows '<x>' allows` |
| The service is not in `FORGE_ACTING_SERVICES` | `403`, `this instance does not admit the acting service <project>/<service>` |
| The person belongs to another identity provider | `403`, `the leave was given by a person this instance's identity provider does not know` |
| The person is unknown, disabled, or without the builder role | `403`, `the person does not have the builder role` |
| The core may not ask about roles ([the hand step](../deploy/identity-provider.md#6-an-acting-service-if-there-is-one)) | `403`, `this instance admits no leave: it may not ask its identity provider about roles` |
| The identity provider did not answer | `503`, `the identity provider could not be asked` |

The platform may refuse with a `403` of its own when an organization does not allow acting for people.

### The reference

An actor may say on what words the person acted: `reference`, in the JSON body of the four routes that
record a person. It is required to confirm a proposal and optional otherwise. It is at most 500
characters, kept as given apart from the space around it, and never interpreted. A session may not give
one. Each refusal is a `400` and records nothing: `an actor needs a reference to confirm`, `a reference is
at most 500 characters`, `a reference needs an actor`. No body, or `{}`, gives none.

Wherever an answer names a person who acted, `acting` is beside it: `null` for an act at the page, else
`{ "actor": "…", "reference": "…" }`, `reference` being `null` when none was given.

## Sign-in

| Route | Does |
|---|---|
| `GET /auth/sign-in?return=<path>` | Starts the code flow with PKCE and redirects to the identity provider |
| `GET /auth/callback` | Exchanges the code, checks state and nonce, stores the session, sets the cookie, and redirects to `return` |
| `POST /auth/sign-out` | Deletes the session and ends the identity provider's session |
| `GET /auth/me` | `{ subject, name, roles: { builder, applicationUser }, csrf }` |
| `GET /auth/token` | `{ accessToken, expiresAt, application }`, refreshed when near expiry; `application` is the application's address or `null` |

## The instance

`GET /api/instance`

```json
{
  "purpose": null,
  "application": "none",
  "running": null,
  "repository": null,
  "address": null,
  "changeInProgress": null,
  "brokerConfigured": false,
  "reachability": []
}
```

`application` is `none`, `changing`, `running` or `failed`. With a purpose, `purpose` is the purpose
document, `running` is `{ version, commit, since }`, and `repository` and `address` are URLs.
`reachability` lists any dependency the core could not reach at start-up.

## Conversations and turns

| Route | Body | Answers |
|---|---|---|
| `GET /api/conversations` | | The caller's conversations, newest first: `id`, `startedAt`, `lastMessage` |
| `POST /api/conversations` | | `201 { id }` |
| `GET /api/conversations/{id}` | | `{ id, startedAt, turns }`; `404` for another builder's conversation |
| `POST /api/conversations/{id}/messages` | `{ "text": "…", "reference": "…" }`, `reference` from an actor only | `202 { id }`, the turn's id; `409` while the conversation's last turn is pending |
| `GET /api/turns/{id}` | | One turn |

A turn:

```json
{
  "id": "t-b3rqfzxk",
  "conversationId": "k-6mmg2iuc",
  "askedBy": "6f92068c-…",
  "askedByName": "Carol",
  "acting": null,
  "text": "How much of widget is reserved, and against which orders?",
  "askedAt": "2026-10-01T10:02:11Z",
  "status": "answered",
  "answer": "3 of widget are reserved: 2 against order o-17 and 1 against o-22.",
  "basis": [ { "tool": "call_reading_operation", "what": "get-item itemId=widget", "at": "2026-10-01T10:02:14Z" } ],
  "proposalId": null,
  "notAnsweredBecause": null,
  "duringChange": null,
  "usage": { "input": 18211, "output": 402 },
  "tookMs": 6120
}
```

`status` is `pending`, `answered` or `not-answered`. The page polls a pending turn every two seconds.

## Proposals

| Route | Answers |
|---|---|
| `GET /api/proposals/{id}` | `{ proposal, status, changeId, cannotConfirm, decidedBy, acting }`; `decidedBy` is who confirmed or discarded it; `cannotConfirm` is `stale` or `change-in-progress` when it cannot be confirmed |
| `POST /api/proposals/{id}/confirm` | `201 { id }`, the change's id, also when the proposal was already confirmed; `409` with the reason otherwise |
| `POST /api/proposals/{id}/discard` | `204` |

Confirm and discard take `{ "reference": "…" }` from an actor. Confirming a confirmed proposal again
answers the same change and leaves its record as it was. Confirming is the only route that causes anything outside the core to change.
[Purpose and checks](purpose.md) has the proposal's shape.

## Changes

| Route | Answers |
|---|---|
| `GET /api/changes` | Every change, newest first: `{ id, request, stage, confirmedBy, acting, startedAt, endedAt, outcome, tokens }` |
| `GET /api/changes/{id}?after=<n>` | The change, with only the steps numbered above `n` |
| `GET /api/changes/{id}/steps?after=<n>` | The change as a stream of events, below |
| `POST /api/changes/{id}/cancel` | `202`; `409` when it has ended. Takes `{ "reference": "…" }` from an actor |

A change:

```json
{
  "id": "c-66ix79z9",
  "request": "Let stock be reserved against an order…",
  "proposalId": "p-7",
  "confirmedBy": "Carol",
  "acting": { "actor": "ankka-smith", "reference": "utterance u-41" },
  "stage": "proving",
  "stages": [ { "stage": "preparing", "at": "2026-10-01T10:10:00Z", "afterStep": 0 } ],
  "cancel": null,
  "limits": { "attempts": 12, "tokens": 15000000, "minutes": 45 },
  "attempts": 3,
  "usage": { "input": 2210043, "output": 61220 },
  "startedAt": "2026-10-01T10:10:00Z",
  "endedAt": null,
  "outcome": null,
  "steps": [
    { "n": 14, "at": "2026-10-01T10:21:40Z", "kind": "check-run", "summary": "Checks failed: 2 type errors",
      "link": "https://github.com/<owner>/<repository>/actions/runs/…", "detail": { } }
  ]
}
```

When the change has ended, `outcome` is `{ result, reason, stageReached, lastTried }`, `result` being
`done`, `failed` or `cancelled`. The page polls a change that has not ended every two seconds, passing
the last step number it has. `stages` is every stage reached, `afterStep` being the last step before it.
Once someone has cancelled, `cancel` is `{ by, at, acting }`.

### A change as a stream

`GET /api/changes/{id}/steps` answers `text/event-stream` and stays open, sending what happens to the
change within two seconds of its being recorded. `after` is the last step the reader already has; without
it, every step is sent. A caller who may not read the change is refused as JSON before any event.

```text
event:stage
data:{"stage":"proving"}

event:step
data:{"n":14,"at":"2026-10-01T10:21:40Z","kind":"check-run","summary":"Checks failed: 2 type errors","link":null,"detail":null}

event:outcome
data:{"outcome":{"result":"done","reason":"…","stageReached":"finishing","lastTried":null},"endedAt":"2026-10-01T10:31:09Z"}
```

| Event | Sent |
|---|---|
| `stage` | Every stage reached, in order with the steps. How the change ended is not sent as a stage |
| `step` | Each step above `after`, once, in order |
| `outcome` | When the change has ended. It is the last event |
| `heartbeat` | After 15 seconds with nothing else sent |

A change just confirmed can be followed at once; `GET /api/changes/{id}` may answer `404` for the moment
before its record begins. The `event` and `data` lines of one event may come in either order. The stream
ends after the outcome, when the token or leave token that opened it expires, or after an hour on a
session. A reader whose stream ended with no outcome opens another with `after` set to the last step it
has: no step is missed or repeated, and the latest stage may be.

## Shapes and errors

The routes answer the core's own records with every field written, including those equal to their
defaults. A field not listed here is safe to ignore. Refusals are JSON:

```json
{ "status": 409, "error": "a change is already in progress" }
```

No answer ever contains a credential.
