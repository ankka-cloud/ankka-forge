# Tasks: A builder under a leave

**Input**: Design documents from `/specs/004-builder-under-a-leave/`

**Prerequisites**: [plan.md](plan.md), [spec.md](spec.md), [research.md](research.md),
[data-model.md](data-model.md), [contracts/](contracts/), [quickstart.md](quickstart.md)

**Tests**: asked for by the plan (research.md R8): every scenario this spec adds to
`features/core/` is a munit test named exactly as the scenario. In each story the tests are
written first and fail, then the implementation makes them pass.

**Organization**: by user story. Each story is usable and testable when its phase ends.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: can run in parallel (a different file, no dependency on an unfinished task)
- **[Story]**: US1, US2 or US3, from spec.md
- All paths are from the repository root. Scala sources are under `core/src/main/scala/forge/`,
  tests under `core/src/test/scala/forge/`.

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: the platform release the feature needs, and the test fixtures every story uses.

- [X] T001 Move everything that names ankka 0.22.0 to 0.23.0 (research.md R1; `core/build.sbt` states the rule): `core/build.sbt`; `application-template/` by `tools/render-template.sh` (review the diff, keep the forge's own files, refresh `Cargo.lock`); the guidance by `tools/fetch-guidance.sh`; the defaults in both scripts; `tools/docs/pyproject.toml` and `uv.lock`; `.github/workflows/docs.yml`; `Descriptors.Protocol` if the SDK's protocol changed; `FakeApplication` and `docs/reference/application-repository.md`. Then `sbt test`, the template's checks as `ci.yml` runs them, and the docs check, all passing before any other task
- [X] T002 In `core/src/test/scala/forge/fakes/TestIdentity.scala`, add what research.md R5 asks of the identity provider: the client-credentials grant on the token endpoint for the core's client and secret, answering a token for the core itself; `GET /admin/realms/{realm}/users/{id}` (`404` for a subject it does not know, else `{"id","enabled"}`); `GET /admin/realms/{realm}/users/{id}/role-mappings/realm/composite` (the person's roles as `[{"name"}]`), both refusing a request without that token with `401`; ways for a test to withdraw and grant a role, disable a person, stop answering (`503`) and refuse the core's client (`403`); a count of how often each person was asked about
- [X] T003 In `core/src/test/scala/forge/fakes/ForgeFixture.scala`, add a client `ActingService(project, service)` beside `Browser` and `Actor`: it signs leave tokens for a person with a key the fixture serves and names to the runtime by `ankka.machines.issuer` and `ankka.machines.jwks-url` (by default valid, for five minutes, allowing `read`, with the fixture's identity provider as the leave's issuer; each of these can be changed, and so can the signing key), and sends `get`, `post` and `send` with `Authorization: Bearer <leave token>` and the header of `testKit.asCaller(Caller.Service(project, service))`; a way to send the same leave token as another service and as the gateway; let the fixture start the core with `FORGE_ACTING_SERVICES` set (default for tests: `meetings/smith`) and restart it with another value, and with a clock the test can move for the directory

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: the configuration, and the access rule that lets a leave reach a handler at all.

**⚠️ CRITICAL**: no story can begin until this phase is complete.

- [X] T004 Add `actingServices: Set[ActingServiceName]` to `Config` in `core/src/main/scala/forge/Config.scala`, read from `FORGE_ACTING_SERVICES` per contracts/configuration.md and data-model.md: comma-separated, trimmed, each entry exactly `project/service` with each part matching `[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?`; unset or empty is the empty set; a malformed entry is added to the configuration problems; add tests of each case, and that no entry of `FORGE_ACTORS` can equal one of `FORGE_ACTING_SERVICES`, to `core/src/test/scala/forge/ConfigSuite.scala`
- [X] T005 Add `CoreAccess.api` in `core/src/main/scala/forge/api/AuthEndpoint.scala`: `Acl.AnyOf(Vector(CoreAccess.acl, Acl.Authenticate(...)))` whose second member answers `AuthDecision.Allow` with a principal of the leave's subject when `request.leave` is present, and `Unauthenticated` otherwise (research.md R2); use it as the `acl` of `ForgeApi` in `core/src/main/scala/forge/api/ForgeApi.scala` and of nothing else; run `sbt test` in `core/` and see every existing suite pass

**Checkpoint**: the core starts on ankka 0.23.0 with `FORGE_ACTING_SERVICES`; every existing test passes; a request with a verified leave reaches `Callers`, which still refuses it.

---

## Phase 3: User Story 1 - A listed service reads the core under a builder's leave (Priority: P1) 🎯 MVP

**Goal**: a listed acting service with a builder's leave reads everything the builder can read; every changing call is refused; an unlisted service, another sender and the gateway are refused.

**Independent Test**: `sbt "testOnly forge.api.LeaveAccessSuite"` passes for the scenarios of this story.

### Tests for User Story 1 ⚠️

> Write these first; see them fail before T007.

- [X] T006 [US1] Create `core/src/test/scala/forge/api/LeaveAccessSuite.scala` on `ChangeScripts`, with one test per scenario of this story in `features/core/leave-access.feature`, each named exactly as its scenario (an outline's rows as `<scenario>: <row>`): a listed acting service reads the core under a builder's leave (every `GET` route of contracts/core-api.md "What a leave opens" answers as the builder's `Browser` does); the conversations are the person's and not another builder's; a leave opens no call that changes anything (the five rows, each `403` with the runtime's words, and nothing changed afterwards: no change begun, the proposal still open, no conversation or turn added); an acting service the instance does not list; an instance that lists no acting service; a listed acting service is never taken for an actor (an actor's token naming `meetings/smith`); a leave token sent by another service (`401 authentication required`); from outside the platform (as the gateway, `401 the token was refused`); the three unverifiable leave tokens (`401 authentication required`); a leave given by a person the identity provider does not know (another issuer, `403`). Add `a leave token and a session together are decided by the leave`; `a leave opens neither sign-in nor the page` (`/auth/me` and `/` under a leave are not answered as the person); `a leave that allows anything but reading opens nothing` (FR-016: every route, `GET` included, is refused); and `the acting service is named from the leave, whatever the call says` (FR-017: a request from an unlisted service whose query, body and headers name `meetings/smith` is refused, and the refusal names the service of the leave). Assert in each refusal that the body holds neither the leave token nor the person's subject, and, over the whole suite, that no captured log line holds a leave token (FR-019), and that the two existing scenarios the spec names in `features/core/access.feature` still pass in `ActorAccessSuite`

### Implementation for User Story 1

- [X] T007 [US1] In `core/src/main/scala/forge/access/Callers.scala`, decide a request with `request.leave` by the leave alone, before the `Authorization` header and the session are looked at (research.md R3): refuse an acting service not in `config.actingServices` and a leave whose issuer is not the instance's, with the words of contracts/core-api.md "Refusals"; answer a `Caller` per data-model.md (`actor` is `project/service` from the leave, `expiresAt` the leave's, `roles` the builder role). Until T011 the builder question is answered by a `BuilderDirectory` trait with one method, created in `core/src/main/scala/forge/access/BuilderDirectory.scala` and wired in `core/src/main/scala/forge/Wiring.scala` to an implementation that asks the identity provider with no remembering (T011 completes it). The leave token's text is read nowhere and logged nowhere
- [X] T008 [US1] Make every test of T006 pass, completing `Callers.scala`, `ForgeApi.scala` and `AuthEndpoint.scala` for whatever the tests show missing; confirm by test that the refusal of a changing route comes before the handler (nothing is written)

**Checkpoint**: US1 works alone: a listed service reads under a leave, and nothing changes.

---

## Phase 4: User Story 2 - The identity provider says who is a builder (Priority: P2)

**Goal**: the builder question is answered by the identity provider, remembered for a minute, and never answered from stale knowledge.

**Independent Test**: `sbt "testOnly forge.access.BuilderDirectorySuite forge.api.LeaveAccessSuite"` passes.

### Tests for User Story 2 ⚠️

> Write these first; see them fail before T010.

- [X] T009 [P] [US2] Create `core/src/test/scala/forge/access/BuilderDirectorySuite.scala` against `TestIdentity` and a clock the test moves: a builder is `Builder`; a person without the role, a disabled person and an unknown subject are `NotBuilder`; a role held through a composite is `Builder`; a second question within 60 seconds asks the identity provider nothing (by its count) and one after 60 seconds asks again; `Unreachable` is never remembered and never replaced by an older answer (a builder asked, the provider stopped, the clock moved 61 seconds: `Unreachable`); `NotAllowed` when the core's client is refused, asked again after 5 seconds; the core's own token is taken once and again only when within 30 seconds of its expiry; a call to the provider that hangs ends within 5 seconds; no log line holds a token
- [X] T010 [US2] Add to `core/src/test/scala/forge/api/LeaveAccessSuite.scala` one test per scenario of this story, named exactly: a leave given by a person without the builder role is refused; a withdrawn builder role is refused within a minute under a leave that still stands (read, withdraw, read again at once is still answered, move the clock 60 seconds, refused); a person made a builder is admitted within a minute; the core refuses a leave when it cannot ask the identity provider (`503`, and the words differ from the role's refusal); an instance that cannot ask about roles admits no leave (`403`); and `a session and an actor are answered while the identity provider cannot be asked about roles`

### Implementation for User Story 2

- [X] T011 [US2] Complete `core/src/main/scala/forge/access/BuilderDirectory.scala` per research.md R5 and R6 and data-model.md: the client-credentials grant through `core/src/main/scala/forge/access/Oidc.scala` (the same token endpoint, address, trust and forwarded headers; the token held in memory until 30 seconds before it expires); the two admin requests with a 5-second timeout; the four answers; `Builder` and `NotBuilder` remembered 60 seconds and `NotAllowed` 5 seconds for each subject on the injected clock, entries dropped when old, at most 1,000 held; `Unreachable` never remembered; failures logged with the status and no token
- [X] T012 [US2] Map the four answers in `core/src/main/scala/forge/access/Callers.scala` to the statuses and words of contracts/core-api.md "Refusals" (`403`, `503`, `403`); in `core/src/main/scala/forge/platform/Startup.scala`, when acting services are listed, try the grant once and log a warning that names the hand step if the core's client is refused or the provider cannot be reached, without stopping the core (FR-011), with a test in `LeaveAccessSuite` that the core starts and logs the warning; make T009 and T010 pass

**Checkpoint**: US1 and US2 work: a withdrawn role is refused within a minute, and nothing is opened on stale knowledge.

---

## Phase 5: User Story 3 - An acting service follows a change over several leave tokens (Priority: P3)

**Goal**: the stream of spec 003 serves a leave: it ends with the leave token, and following again misses nothing.

**Independent Test**: `sbt "testOnly forge.api.ChangeStreamSuite"` passes.

### Tests for User Story 3 ⚠️

- [X] T013 [US3] Add to `core/src/test/scala/forge/api/ChangeStreamSuite.scala` one test per scenario this spec adds to `features/core/change-steps.feature`, named exactly: an acting service follows a change under a leave; a stream opened under a leave ends when its leave token expires (without an `outcome` event); an acting service follows a change to its outcome over several leave tokens (three tokens, every step once and in order, then the outcome: SC-004); an acting service that is not listed does not follow a change; and `following again after the builder role is withdrawn is refused`

### Implementation for User Story 3

- [X] T014 [US3] Make T013 pass. Per research.md R7 nothing in `core/src/main/scala/forge/api/ChangeStream.scala` should need to change; if a test shows otherwise, fix it there and record what was found in research.md under `## Found during implementation`

**Checkpoint**: all three stories work.

---

## Phase 6: Polish & Cross-Cutting Concerns

- [X] T015 [P] Update `docs/reference/core-api.md` (the third way in, what a leave opens, the refusals), `docs/build/follow-a-change.md` (following over several leave tokens) and `docs/reference/configuration.md` (`FORGE_ACTING_SERVICES`) from contracts/
- [X] T016 [P] Update `docs/concepts/roles-and-access.md` (an acting service beside an actor; a role withdrawn under a leave: a minute for a new call, the leave token's life for an open stream; what happens when the identity provider cannot be asked) and `docs/reference/glossary.md` (platform, leave, leave token, acting service, as `GLOSSARY.md` defines them)
- [X] T017 [P] Update `docs/deploy/identity-provider.md` and `deploy/identity-provider.md` with the hand step (service accounts on the core's client; `view-users` of `realm-management`; what it can read and what the core asks), and where an operator lists an acting service
- [X] T018 Run `uv run --project tools/docs docs build` and `docs check`; commit the regenerated `plugin/skills/**/references/**`
- [X] T019 Run quickstart.md "By test" in full: every suite in `core/`, the checker (`0 findings`), the docs check; compare every scenario this spec names with its test's name; record in research.md what was verified and what could not be (the platform's comparison of the sender's certificate)

---

## Dependencies & Execution Order

- **Setup (T001 to T003)**: T001 first and alone; T002 and T003 after it, in either order.
- **Foundational (T004, T005)**: after Setup; block every story.
- **US1 (T006 to T008)**: after Foundational. T007 uses the directory in its simplest form.
- **US2 (T009 to T012)**: after US1. T009 can be written while US1 is built.
- **US3 (T013, T014)**: after US1; independent of US2 except for its last test, which needs T012.
- **Polish (T015 to T019)**: after the stories; T015 to T017 in parallel, then T018, then T019.

### Parallel Opportunities

- T002 and T003 touch different files.
- T009 is a new file with no dependency on US1's implementation.
- T015, T016 and T017 touch different pages.

## Implementation Strategy

### MVP First (User Story 1 Only)

Setup, Foundational, then US1: a listed service reads an instance under a builder's leave, asking
the identity provider on every call. Stop and check: every earlier suite passes, and
`LeaveAccessSuite`'s first story is green.

### Incremental Delivery

US2 makes the builder question cheap and safe over time; US3 proves the stream. Each ends with
every suite passing. The documentation is written once the behaviour is fixed.
