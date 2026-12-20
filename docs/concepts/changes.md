---
title: How a change runs
description: The stages a change passes through from a confirmed proposal to a running application, how a version is proven and replaces the running one, what ends a change, and why nothing happens twice.
kind: concept
related: [build/follow-a-change.md, concepts/purpose-and-checks.md, concepts/agents.md]
---

# How a change runs

A **change** is one attempt to make the application match a confirmed proposal. It starts when a
builder presses **Confirm and build** and ends `done`, `failed` or `cancelled`. One change runs at a
time. A change is a durable workflow in the core: it continues whether or not anyone is watching, and
after the core restarts it carries on from where it was.

```text
            ┌──────────────── check failed / prove failed ───────────────┐
            ▼                                                            │
preparing ─▶ writing ─▶ checking ─▶ proving ─▶ replacing ─▶ finishing ─▶ done
   │           │           │           │           │
   │           │           │           │           └─ not ready, or sweep failed ─▶ putting-back ─▶ failed
   └───────────┴───────────┴───────────┴─ limit reached, or a dependency gave up ─────────────────▶ failed
   └───────────┴───────────┴───────────┴─ cancelled ───────────────────────────────────────────────▶ cancelled
```

## The stages

| Stage | What happens | Leaves when |
|---|---|---|
| `preparing` | On the first change the repository is created from the core's template. A branch `change/<changeId>` is made from `main`, `PURPOSE.md` is committed to it, and the agent's task is created. | All of that exists |
| `writing` | The agent reads the source and the platform's guidance, and stages edits under `src/` and `test/`. | It asks for a check or a proving, or ends its task |
| `checking` | The staged edits become one commit; the core waits for the repository's workflow run on it. | The run concludes |
| `proving` | The commit's image is deployed to the proving copy, and the version is examined there. | Everything passed, or something failed |
| `replacing` | The records people stored are sampled; the version is applied to the running application; the core waits for it to be ready, exposes it the first time, and samples again. | The sample after passes, or something failed |
| `putting-back` | The previous version's descriptor is applied again and awaited. | It is ready |
| `finishing` | `main` is fast-forwarded to the commit, and the instance records the new purpose and version. | Recorded |

`checking` and `proving` go back to `writing` when they fail, with the failure as the result of the
agent's tool, so the agent can correct its work. `replacing` does not go back: once the running
application has been touched, any failure ends the change, after putting the previous version back.

## What proving examines

On the proving copy, in this order:

1. **The fixed parts.** Every protected file in the commit is the template's, and nothing outside the
   agent's paths differs from `main` but `PURPOSE.md`.
2. **The routes.** The version's `/_forge/spec` lists its routes. They must match the purpose's
   operations one for one, with every changing operation marked as changing.
3. **The probe.** Every route is called with no credentials and must refuse.
4. **Every record kind.** Each kind's finding operation answers the core with a list, and its reading
   operation answers for an element of it.
5. **The read-back.** The reading steps of every unchanged check are repeated against the records the
   last successful change left in the proving copy, and must give the answers they gave.
6. **The acceptance checks.** Every check of the proposed purpose runs afresh, with a new run token.

The first failure is what the agent is told, as the check, the answer expected and the answer received.

## Replacing, and the sweep

No acceptance check ever runs against the running application. What the core does do is read: just
before applying the new version it calls each record kind's finding operation and reads up to 25
records of each kind (`FORGE_SWEEP_SAMPLE`); just after the new version is ready, it reads the same
records again. A record that answered before and fails after means the new version cannot read what the
old one wrote, and the previous version is put back. Answers are not compared, the core writes nothing,
and it keeps of each reading only whether it answered. A record a person removed in between is not
counted.

## What ends a change

| Ending | When | The running application |
|---|---|---|
| `done` | The new version is running, ready, and passed the sweep after | The new version |
| `failed` | A limit was reached; a dependency stayed unreachable; the agent gave up; or the replacement was not ready or failed the sweep | The one before the change, put back if it had been replaced |
| `cancelled` | A builder cancelled; the step in progress finishes, then nothing more is edited or deployed | The one before the change |

Every change has limits, fixed when it begins: attempts (check runs and provings together, 12 by
default), model usage (15 million tokens) and elapsed time (45 minutes). A failed change states the
stage it reached, the reason, and the last thing tried. The work of a failed or cancelled change stays
on its branch; `main` is always the running version.

## Why nothing happens twice

Every effect a change has outside the core has a key the outside world can be asked about, and the core
asks before it acts. A step repeated after a restart finds its effect already there and records it.

| Effect | Asked first |
|---|---|
| Create the repository | Does it exist? |
| Record an edit | Does the branch's head carry this edit's `Forge-Edit: <changeId>.<n>` trailer? The ref then moves only from the expected parent. |
| Deploy to the proving copy, replace, put back | Is the service's image already this commit's? |
| Expose | Is the service already exposed? |
| Move `main` | Is `main` already this commit? Fast-forward only. |

The agent's tools work the same way. `check` and `prove` ask the change's workflow for a result keyed
by what is being asked for (the staged content, or the commit), so a tool that runs again after a
restart asks for the same thing and gets the same answer.

## While the core is away

A change cannot advance while the core is stopped, and the running application is unaffected. The core
keeps every workflow awake with a durable timer, so after a restart each change picks up within seconds
without anyone acting.
