# Implementation Plan: An Instance That Builds Itself

**Branch**: `001-describe-build-deploy` | **Date**: 2026-10-01 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/001-describe-build-deploy/spec.md`

## Summary

A forge instance is a fixed **core** and an **application** the core builds for a purpose a
builder states in conversation. The core is one Scala ankka service. It holds the conversation,
turns a request into a proposal with runnable acceptance checks, and on confirmation runs a
change: its agent writes TypeScript into one GitHub repository, the repository's workflow checks
each commit and builds its image, and the core deploys that image first to a permanent proving
copy and then, when every check passes there, as the running application. A builder can ask the
instance about itself; the agent that answers can read and cannot change.

The approach, from [research.md](research.md):

- The core is **Scala**, because only a Scala service can serve a page with sign-in, call
  another service as itself, reach the control plane from inside the cluster and read what its
  agents spent (R1).
- **The core deploys**, through the control plane's API. The repository checks and builds. No
  deploy credential is ever in the repository, and nothing outside the cluster needs to reach in
  (R2). This departs from the specification as first written.
- A change is a **workflow kept awake by a durable timer**, with every outside effect in a step
  that asks before it acts. The code is written by an **autonomous agent** whose tools ask the
  workflow for outside work and wait (R5).
- The application's **access check is a protected module** that supplies the route builders,
  enforced by a protected test in CI and by the core probing every route on the proving copy
  (R6).

## Technical Context

**Language/Version**: The core: Scala 3.9.0 on JDK 21, sbt 1.12. The application and its
template: TypeScript 7 run directly by Node 24 (no build step).

**Primary Dependencies**: ankka 0.9.1 (`ankka-sdk`, `ankka-runtime`, `ankka-http`, `ankka-agent`,
`ankka-controlplane-api`, `ankka-testkit`); jsoniter-scala; nimbus-jose-jwt; the JDK's
`HttpClient`; `kafka-clients` (used only when a broker is configured). The template: the `ankka`
npm package and nothing else at run time.

**Storage**: The platform's: each service's own Postgres database, provisioned by the
installation. The core stores event sourced and key value entities and two views. No other
store.

**Testing**: munit with `AnkkaTestKit` and `TestModelProvider`, with GitHub, the control plane,
the identity provider and the application replaced by HTTP servers in the test. `node --test`
for the template. The reference journey by hand on a local installation
([quickstart.md](quickstart.md)).

**Target Platform**: An ankka 0.9.x installation (local kind or cloud); github.com with GitHub
Actions and GHCR; the Anthropic API.

**Project Type**: A web service with a served page, plus a project template it writes into
another repository.

**Performance Goals**: A step is visible on the page within 10 seconds (the page polls every 2).
A change completes within 45 minutes of confirmation. An answer within 3 minutes.

**Constraints**: No new platform capability. One change at a time. Every outside effect happens
once across restarts. No credential where a model can read it. The application's process runs
at a fixed 100m CPU and 128 Mi. A view lists at most 1,000 rows. Component calls time out at 10
seconds unless raised in the core's own configuration.

**Scale/Scope**: One instance, one operator, a handful of builders and application users, one
application of tens of files. The core is about 17 components
([data-model.md](data-model.md)) and one page.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

`.specify/memory/constitution.md` is the unfilled template: it has no ratified principles, so
there are no gates to evaluate. The check passes because nothing is required, before research
and again after design. If a constitution is ratified before `/speckit-tasks`, this section must
be re-evaluated against it.

In its absence, the design holds itself to the constraints the specification states, which are
the ones a constitution for this project would most likely contain:

| Constraint | Where the design meets it |
|---|---|
| No new platform capability | Every mechanism is in research.md with the platform code it relies on |
| An agent's limits are what it can do, not what it is told | [contracts/agent-tools.md](contracts/agent-tools.md): three agents, three tool sets |
| Nothing is reported as done that was not checked | The proposal becomes the purpose only after the sweep that follows the replacement |
| A failure is legible without logs | `ChangeEntity`'s steps and outcome |

## Project Structure

### Documentation (this feature)

```text
specs/001-describe-build-deploy/
├── plan.md                         # This file
├── research.md                     # Phase 0: platform findings and decisions
├── data-model.md                   # Phase 1: the core's components and state
├── quickstart.md                   # Phase 1: how each story is proven
├── contracts/
│   ├── application-template.md     # The repository: layout, protected parts, the access check
│   ├── purpose-and-checks.md       # Purpose, proposal and acceptance check formats
│   ├── agent-tools.md              # The three agents and their tools
│   ├── core-api.md                 # The core's page, routes and sign-in
│   └── configuration.md            # What the operator supplies
├── checklists/requirements.md
├── superseded/spec-many-apps.md
└── tasks.md                        # Phase 2 (/speckit-tasks; not created here)
```

### Source Code (repository root)

```text
core/                                   # The core: a Scala ankka service
├── build.sbt
├── project/
├── docker-compose.yml                  # Postgres for local runs
├── src/main/scala/forge/
│   ├── Main.scala                      # Registration and configuration
│   ├── domain/                         # Purpose, Proposal, Check, Difference, Version, Step, limits
│   ├── application/                    # Entities, workflows, timed actions, views
│   ├── agents/                         # Conversation, Builder, Judge; their tools and instructions
│   ├── github/                         # Repository, Git data, check runs, logs
│   ├── platform/                       # Control plane client, descriptors, identity provider keys
│   ├── proving/                        # Check runner, probe, read-back, sweep, topic steps
│   ├── access/                         # Sign-in, sessions, the role check
│   └── api/                            # Page, auth, instance, conversation, proposal, change endpoints
├── src/main/resources/
│   ├── application.conf
│   ├── page/                           # index.html, app.js, app.css (no build step)
│   └── guidance/                       # The platform's guidance for this platform version
└── src/test/scala/forge/
    ├── domain/  application/  agents/  api/
    └── fakes/                          # GitHub, control plane, identity provider, application

application-template/                   # What the first commit of the application's repository is
├── .github/workflows/ci.yml
├── forge/                              # Protected: access.ts, main.ts, topics.ts, test/
├── src/components.ts                   # The agent's: starts empty
├── test/
├── package.json  package-lock.json  tsconfig.json  Dockerfile  service.json  README.md
└── …

deploy/
├── service.json                        # The core's own descriptor, to fill in
└── identity-provider.md                # The roles, scope and client to create

tools/
├── render-template.sh                  # Regenerate application-template/'s base from the platform's template on an upgrade
├── fetch-guidance.sh                   # Fetch the guidance bundle for a platform version
├── check-builder-examples.sh           # The Builder's examples type-check and pass, in CI
└── example-application/                # A hand-written application in the forge's style (stock, and an agent)

.github/workflows/ci.yml                # This repository: sbt test, and the template's npm test
```

**Structure Decision**: Two buildable things in one repository. `core/` is the service.
`application-template/` is a complete, testable TypeScript project in its own right, so that the
access check and the guard have their own tests; the core's build packs it, with `guidance/`,
into the core's image. `deploy/` and `tools/` are for the operator and for upgrades.

## How the design is layered

The core is an agentic system, and the order to build it in follows from what depends on what.
The platform supplies the two lowest layers; the plan's work starts at the third.

| Layer | Here | Built |
|---|---|---|
| Model client, retries, streaming | The platform's `AnthropicProvider` | Not built: configured |
| The agent loop | The platform's request agent and autonomous agent | Not built: used |
| Tools | [contracts/agent-tools.md](contracts/agent-tools.md). Each tool is a thin call into the core's own components; none holds a credential | 3rd |
| State | [data-model.md](data-model.md). What a person sees is entities; what orchestrates is the workflow | 1st |
| Permissions | Two modes, as two agents with different tools: answering (reads) and building (writes `src/` and `test/`). No mode is a setting | With the tools |
| Sub-agents | The judge: the same kind of agent, with no tools and no memory | With the check runner |

## Order of work

Each increment ends in something that can be shown. `/speckit-tasks` breaks these down.

0. **Settle the risks** ([research.md](research.md), Risks 1 to 5 and 8). By hand and with
   throwaway code: a descriptor-deployed Scala service calling the control plane; a private GHCR
   image pulled by the cluster; the template's check run timed; a workflow woken by a timer
   across `restartService()`. Nothing else is worth building until 1 and 8 are known.
1. **The application template.** `forge/access.ts`, the guard, `ci.yml`, with their tests.
   Shown by: a hand-written application built from it, deployed by hand, refusing a caller
   without the role.
2. **The core's edges and sign-in.** GitHub, the control plane, descriptors, the identity
   provider, calls to the application; the instance. Shown by: a person signing in to an empty
   instance on an installation.
3. **The first change** (User Story 1). Proposal, change workflow, check runner, `Conversation`
   and `Builder`, a minimal page. Shown by: request 1 of the journey on an installation.
4. **Growing** (User Story 2). Read-back, sweep, putting back; and the probe and protected-path
   checks, so that from here on no version runs without them.
5. **Watching** (User Story 3). Limits, cancellation, the live page.
6. **Asking** (User Story 4).
7. **Restarts** (User Story 5), in every stage.
8. **Access** (User Story 6). Roles end to end, and keys that change.
9. **Agents in the application, then topics** (requests 6 and 7), each behind its own check of
   the platform.
10. **The journey**, whole, and what it measures.

Increment 3 comes as early as it can so that the first question, whether the agent can write a
working ankka service at all, is answered before the rest is built. Sign-in is before it and not
after, because that story's own test needs an application user's token. The probe is in
increment 4: before it the guard test in the repository's checks is the only enforcement of the
access check, so an instance is not put in front of anyone but its builder until then.

## Post-design constitution re-check

No ratified principles; nothing to re-evaluate. The design added no component the
specification's requirements do not call for: each of the 17 in
[data-model.md](data-model.md) traces to a requirement there.

## Complexity Tracking

No constitution violations to justify. Three things in the design are more than the simplest
thing that could work, each because the simpler thing fails a requirement:

| What | Why needed | The simpler thing, and why not |
|---|---|---|
| A heartbeat timer beside each workflow | A workflow is not woken after a restart (R5); FR-054 requires resumption with no action by anyone | The workflow alone: stalls until something messages it |
| Tools that ask the workflow, rather than act | Tools run at least once (R5); FR-055 forbids a repeated effect | Tools that act: a crash repeats a deployment |
| The access check enforced three ways | A TypeScript ACL cannot run a check (R6); FR-005 and FR-027a require that no operation answer without it | A protected file alone: the agent writes the routes that must use it |
