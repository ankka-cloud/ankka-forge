# Implementation Plan: Acting for a person

**Branch**: `003-acting-for-a-person` | **Date**: 2026-12-26 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/003-acting-for-a-person/spec.md`

## Summary

The core's API admits a builder's token from an actor the instance lists, records the actor and
its reference on every act that records a person, and offers a change's steps as server-sent
events. The core stays one Scala ankka service; nothing in the application, its template or the
Builder changes.

The approach, from [research.md](research.md):

- **The actor is the token's `azp` claim**, and the token must carry the core's client as its
  audience, exactly as a session's token does. The existing verifier is reused; no new library, no
  token exchange (R1).
- **`FORGE_ACTORS`** lists the client ids an instance admits. Unset, no token opens the core. The
  core's own client may not be listed (R2).
- **One decision point, in the handler**, replaces `Sessions.builder`: a call with an
  `Authorization: Bearer` header is decided by the token alone; any other call by the session, as
  today, CSRF value included. A token is never stored, refreshed or logged (R3).
- **`Acting(actor, reference)`** is an optional value added to the four records that name a
  person: a change's beginning, a change's cancellation, a proposal's decision, a turn's asking.
  Stored events without it still decode (R4).
- **The reference travels in the JSON body** of the changing call. No body and `{}` mean none
  (R5).
- **`GET /api/changes/{id}/steps?after=<n>`** is the stream: an `sseEvents` route over a source
  that reads the change every half second, sends steps, stages and the outcome, a heartbeat when
  quiet, and ends with the change, the token or an hour (R6).
- The page **shows** the actor and the reference and keeps polling (R7).
- **Every scenario is a munit test named for it** (R8).

## Technical Context

**Language/Version**: Scala 3.9.0 on JDK 21 (the core). Plain JavaScript for the page, unchanged in kind.

**Primary Dependencies**: ankka 0.22.0 (`ankka-{sdk,runtime,http,agent,testkit}`), unchanged;
`nimbus-jose-jwt` 10.9.1, already present; Pekko Streams, as ankka-http brings it.

**Storage**: the core's event-sourced and key-value entities, on the platform's Postgres. Four
event types gain one optional field; no new entity, no migration.

**Testing**: munit through `sbt test` in `core/`, on `ForgeFixture` and `TestIdentity`; the
checker (`speckit-bdd check`) for the features and the glossary.

**Target Platform**: an ankka installation (Kubernetes), the core behind the installation's gateway.

**Project Type**: web service with one served page.

**Performance Goals**: a follower sees a step within 2 seconds of it being recorded (SC-003); the
stream reads the change every 500 ms.

**Constraints**: nothing admitted that was refused before, other than a listed actor's verified
builder token (SC-005); stored events of specs 001 and 002 still decode (FR-026); a token is in no
entity, step, answer or log line (FR-009); a stream is never quiet for longer than 15 seconds
(FR-024), under the server's 60-second idle timeout.

**Scale/Scope**: one instance, one change at a time, a handful of builders and followers. About
8 source files changed and 3 added in `core/`, 3 test suites added, 6 documentation pages.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

`.specify/memory/constitution.md` is the unfilled template: the project has ratified no
principles, so there are no gates to evaluate. The plan holds itself to what the repository does
state: the rules of specs 001 and 002 that this feature touches (FR-014, confirming is the only
route that changes anything outside the core; FR-058 and FR-059, no credential in anything stored
or shown), Conventional Commits, and the checks in `.github/workflows/ci.yml`.

Re-checked after Phase 1: no change. Confirming remains the only route with an effect outside the
core; the token joins the values that are never stored or shown.

## Project Structure

### Documentation (this feature)

```text
specs/003-acting-for-a-person/
├── plan.md              # this file
├── research.md          # R1 to R10
├── data-model.md        # Acting, Caller, and the four records that gain it
├── quickstart.md        # how to see it work, by hand and by test
├── contracts/
│   ├── core-api.md      # what changes in the core's HTTP interface
│   └── configuration.md # FORGE_ACTORS, and what the identity provider must issue
└── tasks.md             # /speckit-tasks
```

### Source Code (repository root)

```text
core/src/main/scala/forge/
├── Config.scala                      # actors: Set[String], from FORGE_ACTORS
├── access/
│   ├── Oidc.scala                    # Identity gains actor and expiresAt
│   ├── Sessions.scala                # unchanged in what a session does
│   └── Callers.scala                 # new: Caller, and the one decision (token or session)
├── api/
│   ├── ForgeApi.scala                # reader/writer through Callers; bodies; the stream route
│   ├── ChangeStream.scala            # new: the source of a change's events
│   └── Wire.scala                    # unchanged
├── application/
│   ├── Acting.scala                  # new: Acting, its codec, the reference's rules
│   ├── ChangeEntity.scala            # Began, CancelRequested, ChangeRecord, CancelRequest
│   ├── ProposalEntity.scala          # Confirmed, Discarded, ProposalState
│   ├── ConversationEntity.scala      # Ask, Turn
│   └── InstanceEntity.scala          # untouched: it records the confirming person's name, as today
└── resources/page/app.js             # shows the actor and the reference

core/src/test/scala/forge/
├── fakes/TestIdentity.scala          # token(...) gains azp; a bearer client beside Browser
├── api/ActorAccessSuite.scala        # features/core/access.feature
├── api/ActingRecordSuite.scala       # features/core/change-record.feature
├── api/ChangeStreamSuite.scala       # features/core/change-steps.feature
└── application/StoredEventsSuite.scala # events stored before this feature still decode

features/core/{access,change-record,change-steps}.feature   # written by the spec
GLOSSARY.md                                                 # written by the spec

docs/reference/{core-api,configuration,glossary}.md
docs/concepts/roles-and-access.md
docs/build/follow-a-change.md
docs/deploy/identity-provider.md
deploy/identity-provider.md
plugin/skills/**/references/**        # regenerated by `uv run --project tools/docs docs build`
```

**Structure Decision**: the feature lives in the core alone, in the packages that already hold
access (`forge.access`), the routes (`forge.api`) and the records (`forge.application`). Three
files are new, each one thing; nothing moves.

## Complexity Tracking

No constitution gates, so no violations to justify.
