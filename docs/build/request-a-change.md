---
title: Request a change
description: Ask an instance to do something more, differently or no longer, read the proposal it answers with, and confirm or discard it.
kind: guide
related: [concepts/purpose-and-checks.md, build/follow-a-change.md, reference/purpose.md]
---

# Request a change

A change starts as a message in a conversation, describing in a few sentences what the application
should do, do differently or stop doing. The instance answers with a proposal, and nothing is built
until a builder confirms it.

## Write the request

Say what the application should do, in terms of what a caller sends and gets back, not how to build it:

```text
Let stock be reserved against an order. Refuse a reservation larger than what is free. An item now
shows how much is free as well as how much is held.
```

- **Name who the caller is when it matters.** "Each customer has a wallet; the customer is whoever is
  calling" makes the application depend on the caller, through the access check's `who()`.
- **Name the topics** when the application should publish or consume messages. Topics need a broker
  the operator configured (`FORGE_BROKER`); without one the proposal leaves them out and says why.
- **Ask for an assistant** when an operation should be answered by a model, such as "a customer can ask
  in plain words whether something is in stock". The application's agents use the application's own
  model key.

Out of scope, and left out of a proposal with the reason: a user interface (the application is an HTTP
API), new crates (the agent cannot add them, so it cannot call another system over HTTP), and anything
that needs a platform capability the Rust SDK does not offer. A request with nothing in scope is declined.

## Read the proposal

The answer ends with the proposal. For an instance with a purpose it shows what changes:

- **Operations** added, altered and removed.
- **Acceptance checks**, each marked new, altered, removed or unchanged. A check is unchanged only when
  it is identical and nothing it calls was altered or removed.
- **The purpose as it will stand**, whole, and what is left out of it and why.

Read the checks most carefully: they, not the agent's own tests, decide whether the change succeeds. A
check that expects the wrong answer will hold the application to it.

## Change it, or confirm it

To change the proposal, say what is wrong in the same conversation. The instance answers with a new
proposal; the old one can no longer be confirmed. Press **Discard** to drop a proposal without a
replacement.

Press **Confirm and build** to start the change. Confirming is refused, with the reason on the page,
when:

| Reason | What to do |
|---|---|
| `stale`: the purpose changed since the proposal was made | Ask again; the new proposal is made from the current purpose |
| `change-in-progress`: another change is running | Wait for it to end, or cancel it |

## Before a change to an application people use

Store a few records through the application first, and note what they read back as. Around the
replacement the core reads a sample of each kind of record before and after; if a record that answered
before fails after, the previous version is put back. After the change, read the records yourself: they
should hold what they held.
