# Feature Specification: The Application Is Written in Rust

**Feature Branch**: `002-rust-application`

**Created**: 2026-12-20

**Status**: Built; not yet run on an installation ([plan.md](plan.md))

**Input**: User description: "Switch the forge to create Rust code instead of TypeScript, now that Rust runs natively on ankka and supports all the async features."

## Context

An instance's application is one ankka service the Builder agent writes. Feature 001 fixed its
language as TypeScript: the template the core commits first, the fixed parts in `forge/`, the
guidance the agent reads, the paths its tools accept, and the workflow that tests and builds every
attempt all assume a TypeScript service run by Node beside the ankka sidecar.

ankka can now host a Rust service the same way, as a **process** beside the sidecar, where until
now a Rust service could only be a WebAssembly module loaded into the runtime. A Rust process can
do everything a process in any language can: any crate, streamed routes, sockets, its own
connections, and handlers that call and wait are `async`. The image is one static executable.

This feature makes the application a Rust process. Nothing about what an instance promises
changes: a builder still states a purpose, confirms a proposal, and gets a service that was proven
before it ran. What changes is what the agent writes and what proves it.

Why Rust for code no person reads:

- **The compiler is a check the agent cannot talk its way past.** A TypeScript attempt that
  type-checks can still fail at run time on a missing field or an unhandled case. A Rust attempt
  that compiles has had its types, its exhaustive matches and its error paths checked, before any
  test runs. More of what the proving copy would have caught is caught earlier, by the workflow.
- **The running application is small.** One static executable in an image with no shell and no
  interpreter, beside a proving copy that is deployed for the life of the instance.
- **The compiler's errors are the best failure report the agent gets.** They name the line, the
  type expected and the type found. The agent learns from the workflow's output alone.

This feature depends on an ankka release that carries Rust process hosting. As of 2026-12-20 that
is on ankka's `main` and in no release: the published crate, the sidecar image and the
marketplace's guidance are at 0.21.0, where a Rust service is a module. Nothing here can be built
against a release until there is one.

## Clarifications

### Session 2026-12-20

- Q: Is a person's token verified in the application's process or by the platform? → A: By the
  platform, through the SDK's authenticated access rule.
- Q: Is formatting a gate on an attempt? → A: No. Linting is; formatting is not checked.
- Q: What does a Rust-writing core do with a TypeScript application? → A: Nothing. No instance
  runs one; TypeScript is removed outright.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - A first application, written in Rust (Priority: P1)

A builder tells an empty instance what it is for and confirms the proposal. The instance creates
the application's repository from a Rust template, the agent writes the service in Rust, the
workflow compiles, lints and tests each attempt and builds its image, and the core proves the
version and puts it into service. The builder does nothing differently from before, and never
sees the language unless they open the repository.

**Why this priority**: It is the feature. Everything else is a consequence of it.

**Independent Test**: Give an empty instance the stock room request from the tutorial, confirm,
and call the running application.

**Acceptance Scenarios**:

1. **Given** an empty instance, **When** a builder confirms the stock room proposal, **Then** the
   application's repository holds a Rust service, its workflow run succeeds, and the change ends
   `done` with every acceptance check passed on the proving copy.
2. **Given** an attempt that does not compile, **When** the workflow run fails, **Then** the agent
   is told the compiler's errors, with file and line, and its next attempt addresses them.
3. **Given** an attempt whose test fails, **When** the workflow run fails, **Then** the agent is
   told which test failed and what it asserted.
4. **Given** a running application, **When** an application user calls a route without a token,
   **Then** the call is refused, as it is today.

---

### User Story 2 - The application grows (Priority: P1)

A builder asks for more. The agent changes the same Rust service, and data people stored through
the earlier version stays readable by the new one.

**Why this priority**: An instance that can be built once and never changed proves nothing new.

**Independent Test**: After story 1, ask for one more operation on the same records, confirm, and
read a record written before the change.

**Acceptance Scenarios**:

1. **Given** a running application with stored records, **When** a second change adds a field to
   a record, **Then** records written before the change still answer after it.
2. **Given** a change that would make an earlier record unreadable, **When** the version is
   proven, **Then** the read-back fails and the version never replaces the running one.

---

### User Story 3 - The fixed parts hold in Rust (Priority: P1)

Whatever the agent writes, every route stays behind the access check, the forge's own endpoint
stays the forge's, topics are named for their deployment, and the agent cannot add a dependency.
A commit that breaks one of these has no image and is never deployed.

**Why this priority**: The fixed parts are why an instance can be trusted with the loop.

**Independent Test**: Commit, in a copy of the template, a route with an access rule of its own, a
topic named as a plain string, and an edit to the dependency list; each fails the workflow or the
core's protected-path check, naming what broke.

**Acceptance Scenarios**:

1. **Given** an attempt with a route that does not go through the access check, **When** the
   workflow runs, **Then** it fails naming the route.
2. **Given** an attempt that edits a protected file, **When** the core examines the commit,
   **Then** the version is refused before it is deployed.
3. **Given** an attempt that names a crate the template does not carry, **When** the workflow
   runs, **Then** it fails to compile and the agent is told the crate is not available.

---

### User Story 4 - A contributor upgrades the platform (Priority: P2)

A contributor moves the forge to a new ankka release with the documented steps: the core's
version, the template rendered from the platform's Rust template, the guidance, and the examples
in the Builder's instructions, which are compiled and tested.

**Why this priority**: Without it the forge is stuck at one release again.

**Independent Test**: Follow the upgrade page against the next ankka release.

**Acceptance Scenarios**:

1. **Given** a new ankka release, **When** the template is rendered and the examples check runs,
   **Then** an SDK change that breaks an example fails the check.

### Edge Cases

- A workflow run that compiles from nothing takes longer than one that type-checks. A change's 45
  minutes and 12 attempts were measured with TypeScript.
- The agent has no shell: it cannot run the compiler, the formatter or the tests itself. It learns
  only from the workflow's result.
- A panic in a handler fails that request and not the process. The agent still cannot see the
  application's log.
- The platform's Rust template names a formatter check in its workflow. An agent that cannot run
  the formatter would fail it on whitespace.

## Requirements *(mandatory)*

### Functional Requirements

**The template**

- **FR-001**: The core MUST create an application's repository from a Rust template made of the
  platform's Rust process template and the forge's fixed parts.
- **FR-002**: The fixed parts MUST provide, in Rust, what `forge/` provides today: the entry
  point, the access check and the only way to declare a route, the `/_forge` endpoint that lists
  the version's routes, components and topics, and the function that names a topic for its
  deployment.
- **FR-003**: The template MUST fix the dependency list and its lock. The agent MUST NOT be able
  to change either, and the template MUST carry the crates a service ordinarily needs, since the
  agent cannot add one.
- **FR-004**: A build of the template MUST fail, naming the route or component, when a route is
  outside the access check, an endpoint claims the forge's prefix, or a topic is not named through
  the forge's function.
- **FR-005**: The access check MUST keep today's decisions: a person holding the application-user
  role, a stand-in user on the proving copy only, the core reading, a probe answered as a caller
  with no credentials, and a local stand-in in local mode only. A person's token MUST be verified
  by the platform, through the SDK's authenticated access rule, and not inside the application's
  process; the fixed parts decide from the verified identity and its roles. The plan MUST show how
  the stand-in, the probe and the core's own calls are admitted beside that rule.

**What the agent may write**

- **FR-006**: The agent's tools MUST accept only the application's source and its tests, at the
  paths a Rust project keeps them, and MUST refuse every other path.
- **FR-007**: The agent MUST register every component in one file of its own, which the fixed
  entry point builds the service from.

**Checking an attempt**

- **FR-008**: The repository's workflow MUST compile, lint and test every commit, then build and
  push its image tagged with the commit, with no credential but the job's own.
- **FR-009**: The workflow MUST NOT check formatting: the agent cannot run a formatter. Linting
  stays a gate.
- **FR-010**: When a run fails, the agent MUST be told the compiler's or the test's own account of
  the failure, with file and line, within the size the agent's tool result allows, and with
  credentials scrubbed as today.
- **FR-011**: The workflow MUST reuse compiled dependencies between runs of one repository, so an
  attempt after the first compiles only what changed.

**The Builder**

- **FR-012**: The Builder's instructions MUST teach the application in Rust by example, and every
  example MUST be compiled and tested in CI.
- **FR-013**: The guidance the Builder reads MUST be the platform's guidance for Rust services at
  the release the template installs.

**The core**

- **FR-014**: The core MUST deploy the application and the proving copy as processes speaking the
  protocol the template's SDK speaks.
- **FR-015**: Proving, replacing, the sweep and putting back MUST behave as they do today. They
  call the application over HTTP and do not depend on its language.

**Existing instances and the documentation**

- **FR-016**: A core MUST write one language, Rust. The TypeScript template, its fixed parts, its
  guidance and its tools are removed, not kept beside the Rust ones. No instance has a TypeScript
  application to carry forward, so nothing is migrated and nothing detects one.
- **FR-017**: Every page, skill and the README MUST describe a Rust application, and the
  limitations page MUST state what changed: the numbers measured again, and what a Rust
  application cannot do.

### Key Entities

- **Application template**: the first commit of every application's repository. Its protected
  files, and their digests, are what the core compares every commit against.
- **Fixed parts**: the protected source the application is built around: entry point, access
  check, route builders, topic naming, and the tests that hold them.
- **Guidance**: the platform's skills and pages for one language at one release, packed into the
  core.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: An empty instance given the tutorial's stock room request reaches a running
  application in one change, within the change's limits, on an installation.
- **SC-002**: The same instance completes a second change that adds to the first, and a record
  stored before it still answers.
- **SC-003**: Of the attempts in SC-001 and SC-002 that fail, none fails for a reason the agent
  was not told in terms it could act on.
- **SC-004**: An attempt after the first in a change gets its workflow result within 10 minutes.
- **SC-005**: Each of the three broken commits in user story 3 produces no image.
- **SC-006**: The core's tests, the template's tests and the Builder's examples pass in CI.
- **SC-007**: The limits in the limitations page are measured with a Rust application and stated.

## Assumptions

- ankka publishes a release that carries Rust process hosting: the crate, a sidecar image at the
  same version, the Rust project template and the Rust guidance in the marketplace. The forge
  pins that release and no branch.
- The application is a process, not a module. A module cannot stream, hold a socket or use every
  crate, and the forge has no reason to give those up.
- One application, one service, one repository, as in feature 001. More than one service per
  instance is a separate feature.
- The builder is a person signed in to the page, as in feature 001.
- The core stays a Scala service. Only the application changes language.
- GitHub's hosted runners compile the application; no installation builds code.
- The existing `forge-application` repository, written in TypeScript by the first instance, is
  left as it is.
