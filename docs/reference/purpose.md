---
title: Purpose and checks
description: The JSON shape of a purpose, a proposal and an acceptance check, every kind of step and expectation, and every rule the core enforces before it stores a proposal.
kind: reference
related: [concepts/purpose-and-checks.md, build/request-a-change.md, reference/core-api.md]
---

# Purpose and checks

A purpose is stored as JSON, shown on the core's page as text, and written into the application's
repository as `PURPOSE.md` with the JSON at its end. A proposal carries a whole purpose. The core refuses
to store a proposal that breaks any rule on this page, and tells the model which, so every proposal a
builder sees can be run.

## Purpose

```json
{
  "revision": 1,
  "summary": "Runs the stock room for a small shop.",
  "operations": [
    { "id": "receive-stock", "method": "POST", "path": "/items/{itemId}/stock", "effect": "changes",
      "answeredBy": "code", "does": "Adds a quantity to an item's stock, creating the item if it is new." },
    { "id": "get-item", "method": "GET", "path": "/items/{itemId}", "effect": "reads",
      "answeredBy": "code", "does": "An item's stock." },
    { "id": "list-items", "method": "GET", "path": "/items", "effect": "reads",
      "answeredBy": "code", "does": "Every item with its stock." }
  ],
  "records": [ { "kind": "item", "read": "get-item", "find": "list-items", "id": "itemId" } ],
  "topics": [],
  "leftOut": [ { "what": "A page for customers", "why": "The application is an HTTP API." } ],
  "checks": [ ]
}
```

| Field | Rule |
|---|---|
| `revision` | 1 for the first change that is done, then one more with each. A new instance has no purpose. |
| `summary` | Required: what the application does, in a sentence. |
| `operations` | At least one; a request with nothing in scope is declined rather than proposed. |
| `operations[].id` | Lowercase letters, digits and hyphens; unique. Stable across revisions while the operation is the same one. |
| `operations[].method` | `GET`, `POST`, `PUT`, `PATCH` or `DELETE`. No two operations share a method and path. |
| `operations[].path` | Starts with `/`; `/_forge` is reserved. `{name}` marks a path parameter. |
| `operations[].effect` | `reads` or `changes`. Only a `GET` may read; a `GET` that changes something is `changes`. |
| `operations[].answeredBy` | `code`, or `agent` when one of the application's agents writes the answer. |
| `records[]` | One per kind of record. `read` and `find` name operations that read; `read`'s path has `{<id>}`; `find` takes no path parameter. Each kind is listed once. |
| `topics[]` | `{ name, direction, carries }`, `direction` being `produces` or `consumes`; each name once. Allowed only when the operator configured a broker. |
| `leftOut[]` | `{ what, why }`: what was asked for and is not in the purpose. |
| `checks` | At least one; ids unique. |

## Proposal

```json
{
  "id": "p-7",
  "request": "Let stock be reserved against an order…",
  "requestedBy": "6f92068c-…",
  "conversationId": "k-6mmg2iuc",
  "turnId": "t-b3rqfzxk",
  "basedOnRevision": 1,
  "purpose": { },
  "difference": {
    "operations": { "added": ["reserve"], "altered": ["get-item"], "removed": [] },
    "checks": { "new": ["reserve-refused-over-free"], "altered": ["item-shows-stock"], "removed": [], "unchanged": ["low-stock-listing"] }
  },
  "at": "2026-10-01T17:36:48Z"
}
```

`difference` is computed by the core. A check is `unchanged` when its JSON is identical and no operation
it calls was altered or removed. A proposal can be confirmed only while `basedOnRevision` is the
instance's current revision and no change is in progress.

## Acceptance check

```json
{
  "id": "receive-then-read",
  "title": "Received stock can be read back",
  "settles": true,
  "steps": [
    { "as": "alice", "call": "receive-stock", "params": { "itemId": "${run}-widget" },
      "body": { "quantity": 5 }, "expect": { "status": 204 } },
    { "as": "alice", "call": "get-item", "params": { "itemId": "${run}-widget" },
      "expect": { "status": 200, "body": { "equals": { "id": "${run}-widget", "stock": 5 } } } }
  ]
}
```

| Field | Meaning |
|---|---|
| `id`, `title` | A unique id, and what the check shows, as a sentence |
| `settles` | `true` (the default) when the records it leaves stay as they are; `false` for one whose state moves on by itself, such as one that waits for a timer. Only settled checks are read back. |
| `steps` | At least one, run in order; the first that fails fails the check |

`${run}` anywhere in a step is replaced by a token unique to each run of the checks.

### Steps

Each step sets exactly one of `call`, `publish` and `expectMessage`.

| Kind | Fields | Meaning |
|---|---|---|
| Call | `as`, `call`, `params`, `query`, `body`, `expect` | A request to the operation `call`, made as the stand-in user `as`. `params` gives every path parameter. |
| Publish | `publish`, `key`, `message` | The core publishes `message` to a topic the application consumes. |
| Expect a message | `expectMessage`, `within`, `includes` | A message including these fields must appear, within 1 to 60 seconds, on a topic the application produces. |

### Expectations

| `expect` | Passes when |
|---|---|
| `status` | The answer has this HTTP status. Required. |
| `body.equals` | The answer, as JSON, equals this. |
| `body.includes` | Every field given is in the answer with this value; for a list, an element including these fields is present. |
| `body.text` | The answer, as text, is exactly this. |
| `body.conveys` | The core's judge decides the answer conveys this statement, and records why. |
| `eventually` | The step is retried until it passes, for 1 to 20 seconds. |

At most one of the `body` forms is set.

### Rules on every check

1. Every `call` names an operation of the same purpose, with every path parameter in `params`, and names
   the stand-in user in `as`.
2. Every step that calls a changing operation has `${run}` in its parameters or body, so every id a check
   creates is unique to the run.
3. `conveys` only on an operation answered by an agent, and it must be followed in the same check by a
   reading step with `equals` or `includes` for what the agent's work stored.
4. `eventually` only on an operation that reads.
5. `publish` names a topic the application consumes, with a message; `expectMessage` names one it
   produces.
6. At least one step expects a `2xx` answer with a body, or a refusal by its status.

## What a run records

For every step: the request made, the answer received, the expectation, whether it passed, how many
times it was tried and, for `conveys`, the judge's reason. A failed check is given to the agent and
shown to the builder as exactly that.
