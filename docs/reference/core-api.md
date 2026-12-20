---
title: The core's HTTP API
description: Every route the core serves — the page, sign-in, and the JSON routes the page calls for the instance, conversations, proposals and changes — with who may call each and what it answers.
kind: reference
related: [concepts/roles-and-access.md, build/follow-a-change.md, reference/purpose.md]
---

# The core's HTTP API

The core serves its page, sign-in, and the JSON routes the page calls, all at its own address. The page
is the only client the routes are designed for; they are stable enough to call from a script or a test
with a signed-in session.

## Who may call what

| Routes | Needs |
|---|---|
| `GET /`, `GET /assets/{file}`, `GET /auth/sign-in`, `GET /auth/callback`, `POST /auth/sign-out` | Nothing |
| `GET /auth/me`, `GET /auth/token` | A session |
| `/api/*` | A session whose person holds the builder role |

- No session on `/api/*`: `401`. A session without the builder role: `403`. The page turns `401` into a
  redirect to sign in.
- Every `POST` under `/api` needs the header `X-Forge-Csrf` with the value `GET /auth/me` returned.
- The session is a cookie, `HttpOnly`, `Secure`, `SameSite=Lax`, holding a random id.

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
| `POST /api/conversations/{id}/messages` | `{ "text": "…" }` | `202 { turnId }`; `409` while the conversation's last turn is pending |
| `GET /api/turns/{id}` | | One turn |

A turn:

```json
{
  "id": "t-b3rqfzxk",
  "conversationId": "k-6mmg2iuc",
  "askedBy": "6f92068c-…",
  "askedByName": "Carol",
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
| `GET /api/proposals/{id}` | `{ proposal, status, changeId, cannotConfirm }`; `cannotConfirm` is `stale` or `change-in-progress` when it cannot be confirmed |
| `POST /api/proposals/{id}/confirm` | `201 { id }`, the change's id, also when the proposal was already confirmed; `409` with the reason otherwise |
| `POST /api/proposals/{id}/discard` | `204` |

Confirming is the only route that causes anything outside the core to change.
[Purpose and checks](purpose.md) has the proposal's shape.

## Changes

| Route | Answers |
|---|---|
| `GET /api/changes` | Every change, newest first: `{ id, request, stage, confirmedBy, startedAt, endedAt, outcome, tokens }` |
| `GET /api/changes/{id}?after=<n>` | The change, with only the steps numbered above `n` |
| `POST /api/changes/{id}/cancel` | `202`; `409` when it has ended |

A change:

```json
{
  "id": "c-66ix79z9",
  "request": "Let stock be reserved against an order…",
  "proposalId": "p-7",
  "confirmedBy": "Carol",
  "stage": "proving",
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
the last step number it has.

## Shapes and errors

The routes answer the core's own records with every field written, including those equal to their
defaults. A field not listed here is safe to ignore. Refusals are JSON:

```json
{ "status": 409, "error": "a change is already in progress" }
```

No answer ever contains a credential.
