# Contract: the core's HTTP interface, as this feature changes it

Read with [spec 001's contract](../../001-describe-build-deploy/contracts/core-api.md), which
stays true except where this page says otherwise. Another program now calls these routes, so this
page is what an actor is written against.

## Access

| Routes | Needs |
|---|---|
| `/api/*` | A session whose roles include the builder role, **or** a bearer token of a builder, issued to a listed actor |

A call with an `Authorization` header is decided by the token alone; a session cookie on the
same call is not read. A call with no `Authorization` header is decided by the session, as before.

**The token** is an access token of the instance's identity provider: RS256, the instance's
issuer, the core's client id (`FORGE_OIDC_CLIENT`, default `ankka-forge`) in `aud`, unexpired,
`realm_access.roles` holding the builder role, and `azp` naming a client listed in `FORGE_ACTORS`
([configuration.md](configuration.md)).

| Case | Answer |
|---|---|
| Expired | `401 { "status": 401, "error": "the token has expired" }` |
| The core's client is not in `aud` | `401`, `the token is not for this instance` |
| Malformed, wrong issuer, bad signature, or a scheme other than `Bearer` | `401`, `the token was refused` |
| The identity provider's keys cannot be fetched | `401`, `the token could not be checked` |
| No `azp` | `403`, `the token names no actor` |
| `azp` not listed | `403`, `this instance does not admit the actor <azp>` |
| No builder role | `403`, `you do not have the builder role` |

- A call with a token needs no `X-Forge-Csrf`. A changing call with a session still does.
- What a token opens is the person's: `GET /api/conversations` lists the conversations of the
  token's `sub`.
- No answer contains any part of a token. The core keeps no token it was called with.
- `/auth/*` and the page are unchanged, and take no bearer token.

## The reference

A changing call may say on what words the person made it.

| Route | Body |
|---|---|
| `POST /api/proposals/{id}/confirm` | `{ "reference": "…" }`. Through an actor, required |
| `POST /api/proposals/{id}/discard` | `{ "reference": "…" }`, optional |
| `POST /api/changes/{id}/cancel` | `{ "reference": "…" }`, optional |
| `POST /api/conversations/{id}/messages` | `{ "text": "…", "reference": "…" }`, `reference` optional |

No body, an empty body and `{}` mean no reference. A reference is trimmed; empty after trimming
is none. Any other field, `actor` included, is ignored.

| Case | Answer |
|---|---|
| Longer than 500 characters (Unicode code points) | `400`, `a reference is at most 500 characters` |
| Given on a call with a session | `400`, `a reference needs an actor` |
| Confirming with a token and no reference | `400`, `an actor needs a reference to confirm` |

Each is refused before anything is recorded: no change begins.

## The record

Wherever a record names a person, `acting` sits beside the name: `null` for an act at the page,
else `{ "actor": "…", "reference": "…" | null }`.

**Change** (`GET /api/changes/{id}`, and each row of `GET /api/changes`)

```json
{
  "id": "c-9",
  "confirmedBy": "Carol",
  "acting": { "actor": "ankka-smith", "reference": "meeting m-12, utterance u-41" },
  "cancel": { "by": "Carol", "at": "2026-12-26T10:14:02Z", "acting": { "actor": "ankka-smith", "reference": null } }
}
```

The change also gains `stages`: every stage reached, as `{ "stage", "at", "afterStep" }`, `afterStep`
being the number of the last step before it.

**Proposal** (`GET /api/proposals/{id}`): `decidedBy`, and `acting` for the decision that stands.

**Turn** (`GET /api/turns/{id}`, and in a conversation): `askedByName`, and `acting`.

Confirming a confirmed proposal again answers `201` with the same change and writes nothing,
whoever asks and whatever reference is or is not given: the first record stands.

## The stream

`GET /api/changes/{id}/steps?after=<n>`

Needs what `GET /api/changes/{id}` needs; refused the same ways, and `404` when there is no such
change, as JSON, before any event. A change just confirmed can be followed at once: the stream says
nothing but heartbeats until its record begins, while `GET /api/changes/{id}` may answer `404` for that
moment, as it always has. Otherwise `200`, `text/event-stream`. `after` is the number of
the last step the follower has; `0`, or absent, is all of them.

Each event is named, and its `data` is one JSON object on one line. As in any event stream, an
event ends at the blank line, and its `event` and `data` lines may come in either order.

```text
event:stage
data:{"stage":"proving"}

event:step
data:{"n":14,"at":"2026-12-26T10:12:44Z","kind":"check-run","summary":"Checks failed: 2 type errors","link":null,"detail":null}

event:heartbeat
data:{}

event:outcome
data:{"outcome":{"result":"done","reason":"…","stageReached":"finishing","lastTried":null},"endedAt":"2026-12-26T10:31:09Z"}
```

| Event | Sent |
|---|---|
| `stage` | Every stage reached, in order with the steps. A stream opened with `after` starts from the stages reached at or after that step, or the latest when there is none, so a stage may repeat across two streams; a step never does. `done`, `failed` and `cancelled` are not sent as stages: the outcome says them |
| `step`, the Step | Each step above `after` once, in order of `n`, within 2 seconds of being recorded |
| `outcome` | Once the change has ended; the last event |
| `heartbeat` | After 15 seconds with nothing else sent |

The stream ends: after the outcome; when the token that opened it expires; after 60 minutes for a
session; when the core restarts. A follower whose stream ended without an outcome follows again
with `after` set to the last step it has, and misses and repeats nothing. An event or a field
not listed here is safe to ignore.

`GET /api/changes/{id}?after=<n>` is unchanged.
