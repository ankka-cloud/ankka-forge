# Contract: the core's HTTP interface, as this feature changes it

Read with [spec 003's contract](../../003-acting-for-a-person/contracts/core-api.md). Nothing
there changes.

## Access: a third way in

A request to `/api` is admitted in one of three ways. The first two are spec 003's.

| The request carries | Sent by | Decided by |
|---|---|---|
| a session cookie | the gateway | the session; a changing call needs the CSRF value |
| `Authorization: Bearer <a builder's token>` | the gateway | the token, naming a listed actor |
| `Authorization: Bearer <a leave token>` | the acting service it names, directly | the leave |

A leave token is admitted when all of these hold:

1. The platform verified it and it came from the service it names.
2. The leave allows `read`.
3. The acting service, as `project/service`, is in `FORGE_ACTING_SERVICES`.
4. The leave's issuer is `FORGE_ISSUER`.
5. The identity provider says the person may sign in and holds the builder role; asked at most
   once a minute for each person.

When a request carries a verified leave, nothing else on it is read.

## What a leave opens

| Route | Under a leave |
|---|---|
| `GET /api/instance` | as the person |
| `GET /api/conversations`, `GET /api/conversations/{id}` | the person's own |
| `GET /api/turns/{id}` | as the person |
| `GET /api/proposals/{id}` | as the person |
| `GET /api/changes`, `GET /api/changes/{id}` | as the person |
| `GET /api/changes/{id}/steps` | as the person; ends no later than the leave token expires |
| every `POST` under `/api` | `403` |
| `/auth/*` and the page | not opened |

Answers have the shapes they have for a session. Where an answer names an actor (`acting.actor`
on a record made earlier), nothing changes: a read records nothing.

## Refusals

Each has the shape every refusal of the core has, `{ "status": 403, "error": "<words>" }`. None
holds any part of a token or the person's subject.

| Status | `error` | When |
|---|---|---|
| `401` | `authentication required` | a service that sends no leave token (`403` before this feature), or one that is malformed, expired, not the platform's, or names another service (the runtime's words, before the core's own code) |
| `401` | `the token was refused` | a leave token that arrives through the gateway, whatever its state |
| `401` | `the token has expired` | following a change with a leave token in the minute of clock allowance after it expired |
| `403` | `the leave is read only` | any route that is not a `GET` (the runtime's words) |
| `403` | `this service does not know what a leave that allows '<x>' allows` | a leave that allows anything but `read` (the runtime's words) |
| `403` | `this instance does not admit the acting service <project>/<service>` | not listed, or none listed |
| `403` | `the leave was given by a person this instance's identity provider does not know` | the leave's issuer is not `FORGE_ISSUER` |
| `403` | `the person does not have the builder role` | not known to the identity provider, disabled, or without the role |
| `403` | `this instance admits no leave: it may not ask its identity provider about roles` | the hand step was not done |
| `503` | `the identity provider could not be asked` | no answer, an error or a timeout, and no answer younger than a minute |

The runtime may also refuse with its own `403` when the organization refuses acting for people
or the leave does not reach it.

## Following a change over several leave tokens

1. `GET /api/changes/{id}/steps` with a leave token. The stream ends when the token expires, at
   most five minutes later, without an `outcome` event.
2. Take a new leave token and follow again with `?after=<n>`, `n` the last step received.
3. Repeat until an `outcome` event arrives.

A role withdrawn meanwhile refuses step 2 within a minute of the withdrawal.
