# Contract: the core's HTTP interface

What the core serves at its own address: a page, the routes the page calls, and sign-in. The
page is the only client; the JSON routes are documented so that tests and the quickstart can
call them directly.

## Access

Every route's declared ACL admits anyone the gateway forwards; the decision is made in the
handler from the session, by one base class, because reading a session is I/O and an ACL may do
none ([research.md](../research.md) R8).

| Routes | Needs |
|---|---|
| `GET /`, `GET /assets/{file}`, `/auth/*` | Nothing |
| `GET /auth/me`, `GET /auth/token` | A session |
| `/api/*` | A session whose roles include the builder role |

- No session on `/api/*`: `401`. A session without the role: `403`. The page turns `401` into a
  redirect to sign in.
- Every `POST` needs the header `X-Forge-Csrf` with the session's value (from `/auth/me`).
- A person with only the application-user role can sign in, sees their token and the
  application's address, and gets `403` from everything under `/api`.

## Sign-in

| Route | Does |
|---|---|
| `GET /auth/sign-in?return=<path>` | Starts the code flow with PKCE; redirects to the identity provider |
| `GET /auth/callback` | Exchanges the code, checks state and nonce, stores the session, sets the cookie, redirects to `return` |
| `POST /auth/sign-out` | Deletes the session, ends the provider's session |
| `GET /auth/me` | `{ subject, name, roles: { builder, applicationUser }, csrf }` |
| `GET /auth/token` | `{ accessToken, expiresAt, application: <address or null> }`, refreshed if near expiry. For calling the application |

## Instance

`GET /api/instance`

```json
{
  "purpose": null,
  "application": "none",
  "running": null,
  "repository": null,
  "address": null,
  "changeInProgress": null,
  "brokerConfigured": false
}
```

With a purpose: `purpose` is the purpose document, `running` is `{ version, commit, since }`,
`repository` and `address` are URLs.

## Conversations and turns

| Route | Body | Answers |
|---|---|---|
| `GET /api/conversations` | | The caller's conversations, newest first |
| `POST /api/conversations` | | `201 { id }` |
| `GET /api/conversations/{id}` | | `{ id, turns: [Turn] }`. `404` if it is another builder's |
| `POST /api/conversations/{id}/messages` | `{ "text": "…" }` | `202 { turnId }`. `409` while the conversation's last turn is pending |
| `GET /api/turns/{id}` | | Turn |

**Turn**

```json
{
  "id": "t-41",
  "text": "How much of widget is reserved, and against which orders?",
  "askedBy": "Carol",
  "askedAt": "2026-10-01T10:02:11Z",
  "status": "answered",
  "answer": "3 of widget are reserved: 2 against order o-17 and 1 against o-22.",
  "basis": [
    { "tool": "call_reading_operation", "what": "get-item itemId=widget", "at": "2026-10-01T10:02:14Z" }
  ],
  "proposalId": null,
  "notAnsweredBecause": null,
  "duringChange": null,
  "usage": { "input": 18211, "output": 402 },
  "tookMs": 6120
}
```

`status` is `pending`, `answered` or `not-answered`. The page polls a pending turn every two
seconds.

## Proposals

| Route | Answers |
|---|---|
| `GET /api/proposals/{id}` | The proposal, with `status` and, when it cannot be confirmed, `cannotConfirm`: `"stale"` or `"change-in-progress"` |
| `POST /api/proposals/{id}/confirm` | `201 { changeId }`. `409` with the same `cannotConfirm` reason otherwise |
| `POST /api/proposals/{id}/discard` | `204` |

Confirming is the only route that causes anything outside the core to change (FR-014).

## Changes

| Route | Answers |
|---|---|
| `GET /api/changes` | Every change, newest first: id, request, stage, outcome, confirmedBy, times, usage |
| `GET /api/changes/{id}?after=<n>` | The change, with the steps numbered above `n` |
| `POST /api/changes/{id}/cancel` | `202`. `409` when it has ended |

**Change**

```json
{
  "id": "c-9",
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
    { "n": 14, "at": "…", "kind": "check-run", "summary": "Checks failed: 2 type errors",
      "link": "https://github.com/…/actions/runs/…", "detail": { "…": "…" } }
  ]
}
```

When ended, `outcome` is `{ result, reason, stageReached, lastTried }` (FR-046). The page polls
a change that has not ended every two seconds with the last step number it has (FR-044).

## Shapes

The JSON above shows the fields the page reads. The routes answer the core's own records as they
are (`Turn`, `ChangeRecord`, `ProposalState` in `core/src/main/scala/forge/application/`), with every
field written, including those equal to their defaults (`api/Wire.scala`); a field not listed here
is safe to ignore.

## Errors

Refusals are JSON: `{ "status": 409, "error": "a change is already in progress" }`. Text shown
to a builder never requires the core's logs to interpret, and never contains a credential.
