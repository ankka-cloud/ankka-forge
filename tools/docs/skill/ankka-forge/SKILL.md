---
name: ankka-forge
description: What an ankka-forge instance is and how a builder uses it — the core and the application it grows, the builder and application-user roles, the purpose and its acceptance checks, proposals, how a change is written, checked, proven on the proving copy and swept around a replacement, the Conversation, Builder and Judge agents, read-only questions, and calling the application with a token. Use for any question about using a forge instance or how it behaves; load it first when unsure which ankka-forge skill applies.
pages:
  - index.md
  - get-started/first-application.md
  - concepts/core-and-application.md
  - concepts/roles-and-access.md
  - concepts/purpose-and-checks.md
  - concepts/changes.md
  - concepts/agents.md
  - concepts/asking.md
  - build/request-a-change.md
  - build/follow-a-change.md
  - build/call-the-application.md
  - reference/purpose.md
  - reference/core-api.md
  - reference/limitations.md
  - reference/glossary.md
---

# Using an ankka-forge instance

An instance is a core that writes, proves and deploys one TypeScript application beside itself, from a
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
