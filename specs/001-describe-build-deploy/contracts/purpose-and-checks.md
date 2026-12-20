# Contract: purpose, proposal and acceptance checks

The purpose is data: the core writes it, shows it to a builder, gives it to the agent, and runs
its checks. This contract fixes its shape. It is stored as JSON, shown as text, and written into
the repository as `PURPOSE.md`.

## Purpose

```json
{
  "revision": 3,
  "summary": "Runs the stock room for a small shop.",
  "operations": [
    {
      "id": "receive-stock",
      "method": "POST",
      "path": "/items/{itemId}/stock",
      "effect": "changes",
      "answeredBy": "code",
      "does": "Adds a quantity to an item's stock, creating the item if it is new."
    },
    {
      "id": "get-item",
      "method": "GET",
      "path": "/items/{itemId}",
      "effect": "reads",
      "answeredBy": "code",
      "does": "An item's held and free stock."
    }
  ],
  "records": [
    { "kind": "item", "read": "get-item", "find": "list-items", "id": "itemId" }
  ],
  "topics": [
    { "name": "shipments", "direction": "produces", "carries": "What to ship when an order is paid." }
  ],
  "leftOut": [
    { "what": "A page for customers", "why": "The application is an HTTP API." }
  ],
  "checks": [ "…see below…" ]
}
```

| Field | Rule |
|---|---|
| `revision` | Starts at 1 with the first change that is done, and increases by one with each. A newly installed instance has no purpose. |
| `operations[].id` | Unique, stable across revisions while the operation is the same one. |
| `operations[].effect` | `reads` or `changes`. A `GET` that changes something is `changes`. |
| `operations[].answeredBy` | `code`, or `agent` when one of the application's agents writes the answer. |
| `records[]` | One per kind of record the application keeps. `read` and `find` must name operations whose effect is `reads`; `find` must take no path parameter (FR-013). Both answer the core for every record of the kind. Where a record belongs to a person, the operation limits a person to their own and does not limit the core. |
| `topics[]` | Present only when the operator has configured a broker. |
| `leftOut[]` | What was asked for and is not in the purpose, and why. |

## Proposal

A proposal is a whole purpose as it would stand, the request it answers, and what differs from
the current purpose.

```json
{
  "id": "p-7",
  "basedOnRevision": 2,
  "request": "Let stock be reserved against an order…",
  "purpose": { "…": "the purpose as it would stand, revision 3" },
  "difference": {
    "operations": { "added": ["reserve"], "altered": ["get-item"], "removed": [] },
    "checks": { "new": ["reserve-refused-over-free"], "altered": ["item-shows-stock"], "removed": [], "unchanged": ["low-stock-listing"] }
  }
}
```

- `difference` is computed by the core, not written by the model. A check is `unchanged` when its
  JSON is identical and no operation it calls was altered or removed.
- A proposal can be confirmed only while `basedOnRevision` is the instance's current revision and
  no change is in progress (FR-016).
- The core refuses to store a proposal that breaks a rule in this contract, and tells the model
  which rule, so a proposal a builder sees is always runnable.

## Acceptance check

```json
{
  "id": "reserve-refused-over-free",
  "title": "A reservation larger than what is free is refused and changes nothing",
  "settles": true,
  "steps": [
    { "as": "alice", "call": "receive-stock", "params": { "itemId": "${run}-widget" },
      "body": { "quantity": 5 }, "expect": { "status": 204 } },
    { "as": "bob", "call": "reserve", "params": { "itemId": "${run}-widget" },
      "body": { "orderId": "${run}-o1", "quantity": 6 }, "expect": { "status": 409 } },
    { "as": "alice", "call": "get-item", "params": { "itemId": "${run}-widget" },
      "expect": { "status": 200, "body": { "equals": { "id": "${run}-widget", "held": 5, "free": 5 } } } }
  ]
}
```

### Steps

| Kind | Fields | Meaning |
|---|---|---|
| Call | `as`, `call`, `params`, `query`, `body`, `expect` | A request to an operation, made as a stand-in user. |
| Publish | `publish`, `key`, `message` | The core publishes a message to one of the purpose's topics. |
| Expect a message | `expectMessage`, `within`, `includes` | A message carrying these fields must appear on the topic within the time. |

- `as` names a stand-in user: any short name. The same name is the same caller throughout a run.
- `${run}` is replaced by a token unique to each run of the checks, so every run works on records
  of its own. A check must put `${run}` in every id it creates.

### What a step expects

| `expect` | Passes when |
|---|---|
| `status` | The answer has this status. Always required. |
| `body.equals` | The answer, as JSON, is equal to this. |
| `body.includes` | Every field given is in the answer with this value; for a list, an element including these fields is present. |
| `body.text` | The answer, as text, is exactly this. |
| `body.conveys` | The core's judge reads the answer and decides it conveys this statement (FR-012a). Allowed only where the operation is `answeredBy: agent`. |
| `eventually` | Seconds, at most 20. The step is retried until it passes or the time is up (FR-032). Allowed only on a step whose operation reads. |

- A step with `conveys` must be followed, in the same check, by a reading step with `equals` or
  `includes` for anything the agent's work stored.
- A step with `eventually` cannot pass on an answer that predates the run, because the ids it
  looks for contain `${run}`.

### Reading back what an earlier version stored (FR-028)

After a change is done, the core keeps the `${run}` token of the run that passed. When the next
version is proven, then for every check that is `unchanged` and has `settles: true`:

- the **trailing reading steps** of the check, those after its last changing step, are repeated
  with the kept token;
- each must meet the same expectation it met then.

`settles: false` marks a check whose stored state moves on its own, such as one that waits for a
timer; it is not read back. The proposal sets it and shows it.

### Rules the core enforces on every check

1. Every `call` names an operation in the same purpose, with every path parameter given.
2. Every changing step that creates something uses `${run}` in its id.
3. `conveys` only on `answeredBy: agent`; `eventually` only on reading steps, and at most 20.
4. At least one step expects a `2xx` answer with a body or a refusal with a status.
5. `publish` and `expectMessage` name topics in the purpose, in the right direction.

## What the core records for each run of a check

For every step: the request made, the answer received, the expectation, whether it passed, how
many times it was tried and, for `conveys`, the judge's reason. A failed check is given to the
agent as exactly that (FR-031) and shown to the builder as exactly that (FR-043).
