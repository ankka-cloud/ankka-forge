---
name: ankka-forge
description: What an ankka-forge instance is and how a builder uses it — the core and the application it grows, the builder and application-user roles, the purpose and its acceptance checks, proposals, how a change is written, checked, proven on the proving copy and swept around a replacement, the Conversation, Builder and Judge agents, read-only questions, and calling the application with a token. Use for any question about using a forge instance or how it behaves; load it first when unsure which ankka-forge skill applies.
---

# Using an ankka-forge instance

An instance is a core that writes, proves and deploys one Rust application beside itself, from a
purpose a builder states in conversation. Everything a builder does goes through the core's page or its
`/api` routes; everything an application user does is a call to the application with a token.

## Rules

1. **Nothing is built until a proposal is confirmed.** A conversation can only answer and store
   proposals. Confirming is the only action with an effect outside the core.
2. **The acceptance checks decide, not the agent's tests.** Read a proposal's checks before confirming;
   a check that expects the wrong answer holds the application to it.
3. **A proposal is immutable and tied to a revision.** To change one, ask again; a proposal made before
   another change landed is `stale` and cannot be confirmed.
4. **One change at a time.** Confirming during a change is refused with `change-in-progress`.
5. **Questions are read-only by construction.** Asking cannot change data, the repository or the
   deployment, whatever the question says. Remedies that need data changed are described, not done.
6. **The application is reached at its own address with a token** for a person with
   `forge-application-user`, copied from the core's page; it lasts five minutes.
7. **A failed change leaves the application as it was.** The page names the stage, the reason and the
   last thing tried; the work stays on `change/<changeId>`.

## Questions to settle before writing a request

- Does the request depend on who is calling? Say so: "the customer is whoever is calling".
- Does it need topics? Name them; they need a broker the operator configured.
- Does any answer come from a model? Then its check will state what the answer must convey.
- Does it need a package beyond the platform's SDK? It cannot have one.

## Mistakes to check for

- Reading an old conversation and taking its failure as current: pick the newest conversation.
- Expecting a change to fix stored data: changes alter code; stored records are only read.
- Treating a `401` from the application as a fault: the token expired; copy a fresh one.

## Reference files

Open the one a task needs; each is one topic and stands alone.

### Start here

- `references/index.md` — An ankka instance that builds its own application — a builder states its purpose in conversation, and the instance writes, proves and deploys a Rust ankka service beside itself.

### Get started

- `references/get-started/first-application.md` — Give an empty instance its purpose — a stock room — confirm the proposal, follow the change to a running application, and call it with your own token.

### Concepts

- `references/concepts/core-and-application.md` — Why an instance is split into a fixed core the operator installs and an application the agent grows, what each holds, and where each runs.
- `references/concepts/roles-and-access.md` — The two roles, builder and application user, how the core checks one, how the platform and the application's fixed access check decide the other, and how the core confirms that for every version.
- `references/concepts/purpose-and-checks.md` — What an instance's purpose is, how a proposal changes it, and how acceptance checks — written with the proposal, run by the core — decide whether a version works.
- `references/concepts/changes.md` — The stages a change passes through from a confirmed proposal to a running application, how a version is proven and replaces the running one, what ends a change, and why nothing happens twice.
- `references/concepts/agents.md` — The core's three agents — Conversation, Builder and Judge — what each is for, the tools each holds, and why what an agent can do is exactly what its tools do.
- `references/concepts/asking.md` — What a builder can ask an instance about itself and its data, where the answers come from, why asking can never change anything, and what it does when it cannot know.

### Use

- `references/build/request-a-change.md` — Ask an instance to do something more, differently or no longer, read the proposal it answers with, and confirm or discard it.
- `references/build/follow-a-change.md` — Watch a change step by step on the core's page, read why a step or a change failed, cancel a change, and see what it cost.
- `references/build/call-the-application.md` — Get a token from the core's page and call an instance's application at its own address, and what each refusal means.

### Reference

- `references/reference/core-api.md` — Every route the core serves — the page, sign-in, and the JSON routes the page and an actor call for the instance, conversations, proposals and changes, and a change's steps as a stream — with who may call each and what it answers.
- `references/reference/purpose.md` — The JSON shape of a purpose, a proposal and an acceptance check, every kind of step and expectation, and every rule the core enforces before it stores a proposal.
- `references/reference/limitations.md` — What a forge instance does not do, and the limits a builder or operator will meet — scope, the agent's toolbox, what proving can and cannot catch, and the platform's own gaps.
- `references/reference/glossary.md` — The terms ankka-forge's documentation uses with a specific meaning — instance, core, application, purpose, proposal, change, proving copy, sweep and the rest.
