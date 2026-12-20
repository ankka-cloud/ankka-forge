---
title: Purpose and acceptance checks
description: What an instance's purpose is, how a proposal changes it, and how acceptance checks — written with the proposal, run by the core — decide whether a version works.
kind: concept
related: [reference/purpose.md, build/request-a-change.md, concepts/changes.md]
---

# Purpose and acceptance checks

The **purpose** is the instance's statement of what its application does: a summary, the operations it
offers and whether each reads or changes, the kinds of record it keeps, the topics it uses, what was
left out and why, and the **acceptance checks**. It is data. The core writes it, shows it to a builder,
gives it to the agent and runs its checks. A newly installed instance has none. Each change that is
done replaces it with the purpose its proposal described, and raises its revision by one.

## A proposal is a whole purpose

A builder's request is answered with a **proposal**: the purpose as it would stand afterwards, the
request it answers, and the difference from the current purpose, which the core computes rather than
the model writing it:

```json
{
  "operations": { "added": ["reserve"], "altered": ["get-item"], "removed": [] },
  "checks": { "new": ["reserve-refused-over-free"], "altered": ["item-shows-stock"], "removed": [], "unchanged": ["low-stock-listing"] }
}
```

A proposal is immutable. Asking for something different produces a new proposal. A proposal can be
confirmed only against the revision it was made from and only while no change is in progress, so two
builders confirming at once cannot both win, and a proposal made before another change landed cannot
be confirmed over it.

The core refuses to store a proposal that breaks a rule of the purpose's shape, and tells the model
which rule, so every proposal a builder sees can be run.

## Every kind of record can be found and read

For every kind of record the application keeps, the purpose names an operation that finds them (a
listing with no path parameter) and one that reads one back. Both only read, and both answer the core
for every record whoever it belongs to. They are what lets a builder ask the instance about any record,
and what the core reads around a replacement to make sure the new version can read what the old one
wrote. A request that never mentions listing still gets one, for this reason.

## An acceptance check is a sequence of requests

A check is a short script of requests to the application, each made as a named stand-in user, with the
answer each must get:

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

- **`${run}`** is replaced by a token unique to each run, so every run works on records of its own and
  a listing can never pass on records an earlier run left.
- **Stand-in users** are any short names; the same name is the same caller throughout a run, so "a
  second vote from the same voter is refused" can be written.
- **An answer a model wrote** cannot be checked word for word. Its step states what the answer must
  convey, and the core's judge decides, recording its reason; whatever the agent's work stored is then
  read back exactly.
- **A listing that trails a write** is retried for up to 20 seconds with `eventually`.

## The checks are the core's, not the agent's

The agent writes the application and its own tests, and could make its own tests pass by weakening
them. The acceptance checks are part of the purpose, which the agent cannot change; the core runs them
itself against the proving copy, and they alone decide whether a version can run. The agent is shown
each failure as the check, the answer expected and the answer received.

## Old data is read back with new code

The proving copy keeps what earlier versions stored in it. When a change is done, the core keeps the
run token of the checks that passed. When the next version is proven, the core first repeats the
reading steps at the end of every unchanged check against the records that run left, before running
any check afresh. Each must get the answer it got then. That is how a version that cannot read what its
predecessor wrote fails on the proving copy rather than on people's data. A check whose stored state
moves on its own, such as one that waits for a timer, is marked `settles: false` and is not read back.

[Purpose and checks](../reference/purpose.md) lists every field and every rule.
