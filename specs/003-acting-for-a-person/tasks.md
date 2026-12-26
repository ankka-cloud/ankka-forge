# Tasks: Acting for a person

**Input**: Design documents from `/specs/003-acting-for-a-person/`

**Prerequisites**: [plan.md](plan.md), [spec.md](spec.md), [research.md](research.md),
[data-model.md](data-model.md), [contracts/](contracts/), [quickstart.md](quickstart.md)

**Tests**: asked for by the plan (research.md R8): every scenario in `features/core/` is a munit
test named exactly as the scenario. In each story the tests are written first and fail, then the
implementation makes them pass.

**Organization**: by user story. Each story is usable and testable when its phase ends.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: can run in parallel (a different file, no dependency on an unfinished task)
- **[Story]**: US1, US2 or US3, from spec.md
- All paths are from the repository root. Scala sources are under `core/src/main/scala/forge/`,
  tests under `core/src/test/scala/forge/`.

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: the test fixtures every story's tests use. No production code.

- [ ] T001 Add `azp: Option[String] = None` to `TestIdentity.token` in `core/src/test/scala/forge/fakes/TestIdentity.scala`, written as the `azp` claim when given; add ways to mint the four faulty tokens of `features/core/access.feature`'s outline (expired; malformed text; signed by a second realm's key with another issuer; audience other than `ankka-forge`)
- [ ] T002 Add a bearer client `Actor(token: String)` beside `Browser` in `core/src/test/scala/forge/fakes/ForgeFixture.scala`: `get`, `post` (with an optional JSON body) and `send`, each sending `Authorization: Bearer <token>` and no cookie; let `Browser.post` take an optional JSON body too; let the fixture start the core with `FORGE_ACTORS` set (default for tests: `smith`) and restart it with another value
- [ ] T003 Add helpers to `core/src/test/scala/forge/fakes/ChangeScripts.scala`: `propose` and `confirm` for an `Actor` (confirm takes a reference), and `events(response)` that reads a `text/event-stream` body line by line into the decoded objects and heartbeats of contracts/core-api.md, "The stream"

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: the configuration and the one decision every story's routes go through.

**⚠️ CRITICAL**: no story can begin until this phase is complete.

- [ ] T004 Add `actors: Set[String]` to `Config` in `core/src/main/scala/forge/Config.scala`, read from `FORGE_ACTORS` per contracts/configuration.md: comma-separated, trimmed, each matching `[A-Za-z0-9][A-Za-z0-9._-]{0,63}`, unset or empty is the empty set; a malformed entry, or one equal to the OIDC client id, is added to the configuration problems; add tests of each case to a new `core/src/test/scala/forge/ConfigSuite.scala`
- [ ] T005 [P] Add `actor: Option[String]` (the `azp` claim) and `expiresAt: Instant` (the `exp` claim) to `Identity` in `core/src/main/scala/forge/access/Oidc.scala`, set in `Oidc.identity`; keep `verifyAccessToken`'s checks as they are and make its failure message fixed words, never the library's (research.md R3)
- [ ] T006 Create `core/src/main/scala/forge/access/Callers.scala`: `Caller(subject, name, roles, actor: Option[String], expiresAt: Option[Instant])` and `Callers(sessions, oidc, config)` with `builder(request, changing: Boolean): Caller`, deciding per research.md R3 and data-model.md "Caller": a call with an `Authorization` header is decided by the token alone (a scheme other than `Bearer` is refused as a token that cannot be verified), with the refusals and words of contracts/core-api.md "Access" in the order verify, actor, role; a call with no `Authorization` header goes to `Sessions.builder` unchanged. The token is passed to nothing and logged nowhere
- [ ] T007 Replace `sessions.builder` with `Callers.builder` in every route of `core/src/main/scala/forge/api/ForgeApi.scala` (`reader()` and `writer()` return a `Caller`; routes use `caller.subject` and `caller.name` where they used the person's); `core/src/main/scala/forge/api/AuthEndpoint.scala` is untouched; run `sbt test` in `core/` and see every existing suite pass

**Checkpoint**: the core starts with `FORGE_ACTORS`; every existing test passes; routes decide through one function.

---

## Phase 3: User Story 1 - An actor calls the core with a builder's token (Priority: P1) 🎯 MVP

**Goal**: a listed actor carrying a builder's token can read and change everything that builder can at the page, with no session and no CSRF value; nobody else gains anything.

**Independent Test**: `sbt "testOnly forge.api.ActorAccessSuite"` passes, and quickstart.md step 1 answers as written.

### Tests for User Story 1 ⚠️

> Write these first; see them fail before T009.

- [ ] T008 [US1] Create `core/src/test/scala/forge/api/ActorAccessSuite.scala` on `ChangeScripts`, with one test per scenario of `features/core/access.feature`, each named exactly as its scenario (the outline's four rows as `a token that cannot be verified is refused: <fault>`): a builder's token opens the core without a session (every read route answers as the builder's `Browser` does); a changing call with a token needs no CSRF value (discarding); a person without the builder role; the four unverifiable tokens, each `401` as a call with no session; an actor not listed; no actor named; an instance that lists no actor; the conversations are the person's and not another builder's; a session's changing call still needs the CSRF value; a token issued after the role is withdrawn; a refused token is not rescued by a session. Add two tests for the spec's edge cases: `an actor confirming a stale proposal is refused as at the page` and `an actor confirming while a change is in progress is refused as at the page`, each comparing status and words with the same call from a `Browser`; and `an Authorization header of another scheme is refused`. Assert in each refusal that the body does not contain the token (FR-008)

### Implementation for User Story 1

- [ ] T009 [US1] Make `ActorAccessSuite` pass: complete `core/src/main/scala/forge/access/Callers.scala` and `core/src/main/scala/forge/api/ForgeApi.scala` for whatever the tests show missing (the conversation owner index keyed by the token's `sub`; turns asked in the person's name; a `401` for a non-`Bearer` scheme)
- [ ] T010 [US1] Add to `ActorAccessSuite` a test `an actor takes a request from a question to an outcome`: ask through an `Actor`, read the turn until it names a proposal, confirm, poll the change to `done` with no `Browser` involved (SC-001); in this phase confirm with no body, as the page does; T021 adds the reference
- [ ] T011 [P] [US1] Extend `core/src/test/scala/forge/CredentialsSuite.scala`: after a change driven through an `Actor`, the token appears in nothing the core stored or answered, and in no line the core logged during the run, read from a logback `ListAppender` attached to the root logger for the test (FR-009, research.md R9)

**Checkpoint**: an actor can drive an instance by polling. This is the MVP.

---

## Phase 4: User Story 2 - A change says who acted, and on what words (Priority: P2)

**Goal**: every act that records a person records the actor and the reference; confirming through an actor needs a reference; records written before this feature read as acts at the page.

**Independent Test**: `sbt "testOnly forge.api.ActingRecordSuite forge.application.StoredEventsSuite"` passes, and quickstart.md steps 2 and 3 answer as written.

### Tests for User Story 2 ⚠️

> Write these first; see them fail before T014.

- [ ] T012 [P] [US2] Create `core/src/test/scala/forge/api/ActingRecordSuite.scala` on `ChangeScripts`, one test per scenario of `features/core/change-record.feature`, each named exactly as its scenario: confirmed through an actor names the person, the actor and the reference; confirmed at the page names no actor; the actor is taken from the token (a body with `"actor": "scribe"` is ignored); a reference without an actor is refused and no change begins; 501 characters refused, 500 accepted; confirming through an actor without a reference is refused and no change begins; an actor may discard without a reference; the list of changes shows the actor; confirming twice keeps the first record; discarded, cancelled and asked through an actor each name the actor and the reference. Assert the shapes of contracts/core-api.md "The record"
- [ ] T013 [P] [US2] Create `core/src/test/scala/forge/application/StoredEventsSuite.scala`: decode, with each entity's own event serializer, literal JSON of `ChangeEvent.Began`, `ChangeEvent.CancelRequested`, `ProposalEvent.Confirmed`, `ProposalEvent.Discarded` and `TurnEvent.Asked` exactly as `main` writes them today (capture each by encoding with the code before T014), and of `ChangeRecord`, `ProposalState` and `Turn` states; each decodes with `acting` empty (FR-026)

### Implementation for User Story 2

- [ ] T014 [US2] Create `core/src/main/scala/forge/application/Acting.scala`: `Acting(actor: String, reference: Option[String])` with its codec, and `Reference.of(given: Option[String], actor: Option[String], required: Boolean): Either[String, Option[Acting]]` applying data-model.md's rules and contracts/core-api.md's words (trim; empty is none; at most 500 Unicode code points; none without an actor; required to confirm through an actor)
- [ ] T015 [P] [US2] Add `acting: Option[Acting] = None`, last, to `ChangeEvent.Began`, `BeginRecord`, `ChangeRecord`, `ChangeEvent.CancelRequested` and `CancelRequest` in `core/src/main/scala/forge/application/ChangeEntity.scala`, carried from command to event to state; a second cancel still writes nothing
- [ ] T016 [P] [US2] Add `acting: Option[Acting] = None`, last, to `ProposalEvent.Confirmed`, `ProposalEvent.Discarded`, `Confirm`, `Discard` and `ProposalState` in `core/src/main/scala/forge/application/ProposalEntity.scala`; a second confirm or discard still writes nothing
- [ ] T017 [P] [US2] Add `acting: Option[Acting] = None`, last, to `Ask` and `Turn` in `core/src/main/scala/forge/application/ConversationEntity.scala`
- [ ] T018 [US2] Carry `acting` from the confirming call to the change's record: add it to `StartChange` and to the workflow's own stored flow state in `core/src/main/scala/forge/application/ChangeWorkflow.scala` (optional, defaulting to none, so a workflow already running still decodes) and to `ForgeApi.startChange`, and pass it to `BeginRecord` where the workflow begins the record
- [ ] T019 [US2] In `core/src/main/scala/forge/api/ForgeApi.scala`: give `confirm`, `discard` and `cancel` an optional body `{ "reference": … }` decoded by a `FromBody` that reads no body, an empty body and `{}` as none (research.md R5); add `reference` to `Message`; build `acting` with `Reference.of` from the caller's actor before any entity is called, answering `400` with its words; pass it to `Confirm`, `Discard`, `CancelRequest`, `Ask` and `startChange`; add `acting` to `ChangeSummary`; confirming a confirmed proposal still answers the same change first
- [ ] T020 [US2] Show the record on the page in `core/src/main/resources/page/app.js`: where it shows who confirmed, cancelled and asked, on a proposal that has been confirmed or discarded, and in the list of changes, add "through `<actor>`" and, when present, the reference, as text; no other behaviour changes (research.md R7)
- [ ] T021 [US2] Update T010's test in `core/src/test/scala/forge/api/ActorAccessSuite.scala` to confirm with a reference and assert the change's `acting`, and run `sbt test` in `core/`: `ActingRecordSuite`, `StoredEventsSuite` and every earlier suite pass

**Checkpoint**: a change confirmed through an actor says so, on the API and on the page.

---

## Phase 5: User Story 3 - A change's steps arrive as they happen (Priority: P3)

**Goal**: one open call delivers a change's stages, steps and outcome as they are recorded, resumes from a step number, and ends with the change or the token.

**Independent Test**: `sbt "testOnly forge.api.ChangeStreamSuite"` passes, and quickstart.md step 4 prints as written.

### Tests for User Story 3 ⚠️

> Write these first; see them fail before T023.

- [ ] T022 [US3] Create `core/src/test/scala/forge/api/ChangeStreamSuite.scala` on `ChangeScripts`, one test per scenario of `features/core/change-steps.feature`, each named exactly as its scenario, driving a change with the fixture's scripts and reading `GET /api/changes/{id}/steps` with T003's `events`: each step as it is recorded, within 2 seconds (SC-003); each stage the change reaches, including two entered within one tick, in order with the steps; `after=3` of 5 gives steps 4 and 5 only; `after` above the last gives nothing; the outcome is the last event and the stream ends; an ended change gives its steps, its outcome and ends; no such change is `404` as JSON; a builder follows by session and by token; an application user is refused; the stream ends when its token expires (a token of a few seconds); a quiet stream sends a heartbeat (with the quiet interval shortened for the test); the change can still be read by asking again. Add `a stream opened with a session ends after its longest life` (with `longest` shortened for the test; FR-022), and `a follower that follows again misses and repeats no step` (SC-004): drop the connection mid-change, follow again with the last `n`, compare with the change's record

### Implementation for User Story 3

- [ ] T023 [US3] Add `stages: Vector[StageReached] = Vector.empty` to `ChangeRecord` in `core/src/main/scala/forge/application/ChangeEntity.scala` per data-model.md "StageReached", from `Began` and `StageEntered`. Then create `core/src/main/scala/forge/api/ChangeStream.scala`: `ChangeStream.of(read: Int => ChangeRecord, after: Int, endsAt: Option[Instant], clock, tick = 500.millis, quiet = 15.seconds, longest = 60.minutes): Source[SseEvent, NotUsed]` per research.md R6 and data-model.md "A change's stream": on each tick read the steps above the last sent and the stages reached; send every stage and step not yet sent, merged in order, the outcome with `endedAt` and complete; a heartbeat (`SseEvent.heartbeat`) after `quiet` with nothing sent; complete at `endsAt` or after `longest`. Each object is compact JSON on one line, sent with `SseEvent.text`; `Step` is written with its existing codec. A failed read ends the stream; nothing is logged with a header in it
- [ ] T024 [US3] Add the route to `core/src/main/scala/forge/api/ForgeApi.scala`: `sseEvents("/changes/{id}/steps")`, which decides the caller with `reader()`, reads `after` from the query and the change once (answering `404 no such change` before any event), all in the handler and not in the source, then returns `ChangeStream.of` reading `ChangeEntity.since` with the component client, with `endsAt` the caller's `expiresAt`
- [ ] T025 [US3] Run `sbt test` in `core/`: `ChangeStreamSuite` and every earlier suite pass; `GET /api/changes/{id}?after=<n>` and the page's polling are unchanged (FR-023)

**Checkpoint**: all three stories work, each on its own.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: the documentation, and the proof that the whole agrees.

- [ ] T026 [P] Update `docs/reference/core-api.md` from contracts/core-api.md: access by token, the reference's bodies and refusals, `acting` on the change, proposal and turn, and the stream with its framing and how to resume; say the page is no longer the only client
- [ ] T027 [P] Update `docs/reference/configuration.md` with `FORGE_ACTORS`, and `docs/deploy/identity-provider.md` and `deploy/identity-provider.md` with a client for an actor: its audience mapper for the core's client and what its tokens must carry, from contracts/configuration.md
- [ ] T028 [P] Update `docs/concepts/roles-and-access.md` (an actor is not a builder; what a listed actor can do, for how long, and what is recorded), `docs/build/follow-a-change.md` (following a change as a stream, beside polling) and `docs/reference/glossary.md` (actor, reference, follower, as `GLOSSARY.md` defines them)
- [ ] T029 Regenerate the documentation's outputs with `uv run --project tools/docs docs build` from the repository root, so the copies under `plugin/skills/` and the site's indexes follow T026 to T028; commit what it writes and edit none of it by hand
- [ ] T030 Run the whole check: `sbt test` in `core/`; the checker from the repository root, as quickstart.md gives it, printing `0 findings`; and compare the test names of `ActorAccessSuite`, `ActingRecordSuite` and `ChangeStreamSuite` with the scenario names in `features/core/`: every scenario has a test of its name
- [ ] T031 Walk quickstart.md "By hand" as far as a development machine allows (the fixture's core with `FORGE_ACTORS=smith` and `TestIdentity`'s tokens stand in for an installation); record in `specs/003-acting-for-a-person/quickstart.md` what was verified on the machine and what waits for an installation with a real identity provider

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: no dependencies.
- **Foundational (Phase 2)**: after Setup. T004 and T005 are independent; T006 needs both; T007 needs T006. Blocks every story.
- **User Story 1 (Phase 3)**: after Foundational.
- **User Story 2 (Phase 4)**: after Foundational. Its actor-side tests need a token to be admitted, which Foundational gives; it does not need Phase 3's tests, but T021 touches T010's test, so run it after Phase 3 when both are built.
- **User Story 3 (Phase 5)**: after Foundational. Independent of Phase 4.
- **Polish (Phase 6)**: after the stories it documents; T029 after T026 to T028; T030 and T031 last.

### Within Each User Story

- Tests first, failing; then the implementation.
- US2: T014 before T015 to T017 (they use `Acting`); T015 to T017 before T018 and T019; T020 after T019.
- US3: T023 before T024.

### Parallel Opportunities

- T004 beside T005.
- T011 beside T009 and T010.
- T012 beside T013; T015, T016 and T017 beside each other.
- T026, T027 and T028 beside each other.
- With Foundational done, Phases 3, 4 and 5 can be built by different people; `ForgeApi.scala` is touched by T009, T019 and T024, so merge those in that order.

## Parallel Example: User Story 2

```bash
# The two test files, together:
Task: "Create core/src/test/scala/forge/api/ActingRecordSuite.scala"            # T012
Task: "Create core/src/test/scala/forge/application/StoredEventsSuite.scala"    # T013

# After T014, the three records, together:
Task: "Add acting to core/src/main/scala/forge/application/ChangeEntity.scala"        # T015
Task: "Add acting to core/src/main/scala/forge/application/ProposalEntity.scala"      # T016
Task: "Add acting to core/src/main/scala/forge/application/ConversationEntity.scala"  # T017
```

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Phases 1 and 2.
2. Phase 3. Stop and validate: an actor drives an instance by polling; the page is as it was.

### Incremental Delivery

1. Setup and Foundational: the core starts with `FORGE_ACTORS` and decides every call in one place.
2. User Story 1: an actor is admitted. Usable alone.
3. User Story 2: what an actor does is on the record, and confirming needs a reference. From here the smith can be designed against the contract.
4. User Story 3: the stream.
5. Polish: the documentation says all of it.

## Notes

- Commit after each task, with a Conventional Commits header scoped `003`.
- A test is named exactly as its scenario; a scenario that changes is changed in the feature file first, and the checker run again.
- Nothing here tags, publishes or deploys. `deploy/service.json` is not changed.
- T013 captures today's stored JSON before T015 to T017 change the types: do it first in Phase 4.
