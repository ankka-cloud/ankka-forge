---

description: "Task list for An Instance That Builds Itself"
---

# Tasks: An Instance That Builds Itself

**Input**: Design documents from `/specs/001-describe-build-deploy/`

**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/, quickstart.md

**Tests**: Included where plan.md (research.md R18) and quickstart.md Part 1 name a suite, because
those suites are how the stories are proven without an installation. They are written alongside
the code they cover, not before it.

**Organization**: Tasks are grouped by user story. Stories build on one another in priority
order: each needs a running application, which User Story 1 delivers.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (US1 to US6)
- Every task names the files it writes

## Path Conventions

- The core: `core/src/main/scala/forge/…`, tests in `core/src/test/scala/forge/…`
- The application's template: `application-template/…`
- Short names below are in [data-model.md](data-model.md) and [contracts/](contracts/); `R<n>`
  refers to a section of [research.md](research.md)
- Tasks done by hand on an installation record their result in the file they name

## Implementation notes

Where the code ended up differs from some task descriptions; the behaviour each task names is there.

- **Steps** (T042 to T044): one file, `core/src/main/scala/forge/application/Steps.scala`, not three.
- **Endpoints** (T049, T064): `api/ForgeApi.scala` holds the instance, conversation, proposal and
  change routes; `api/AuthEndpoint.scala` and `api/PageEndpoint.scala` the others.
- **Views** (T048): replaced by exact lists, `InstanceState.changes` and `OwnerIndexEntity`. A view
  trails its writes, and a builder who has just started a conversation or confirmed a change should
  see it at once; the lists are short.
- **Proving** (T045, T053 to T057): `proving/CheckRunner.scala` (runner and expectations) and
  `proving/Proving.scala` (spec match, probe, protected paths, read-back, sweep).
- **Limits and outcomes** (T065 to T067): in `ChangeWorkflow.scala` (`writing`, `refusal`, `outside`,
  `ending`) rather than separate files.
- **The page** (T050, T061, T069, T075): `resources/page/index.html`, `app.js`, `app.css`, written once
  with everything the stories ask of it.
- **Wiring**: `forge/Wiring.scala` holds what components need that is not a component, as ankka-cloud
  does; `forge/Forge.scala` is the inventory; `Wiring.Pace` lets tests wait in milliseconds.
- **The Builder's guidance**: `tools/example-application/` is the worked example from the Builder's
  instructions, verified with `tsc`, `npm test` and through the real sidecar.

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Two buildable projects and this repository's own checks.

- [X] T001 Create the core's sbt project: `core/build.sbt` (Scala 3.9.0; ankka 0.9.1 `ankka-sdk`, `ankka-runtime`, `ankka-http`, `ankka-agent`, `ankka-controlplane-api`, `ankka-testkit` % Test; jsoniter-scala; nimbus-jose-jwt; `kafka-clients`; munit; `Test / fork := true`; Docker packaging as in the platform's Scala template), `core/project/build.properties`, `core/project/plugins.sbt`, `core/docker-compose.yml`, `core/src/main/resources/logback.xml`, `core/src/main/resources/application.conf` setting `ankka.ask-timeout = 240s` (component calls are otherwise cut off at 10 seconds, and a turn may run 180), and an empty `core/src/main/scala/forge/Main.scala` that starts a service with no components
- [X] T002 [P] Write `tools/render-template.sh`: run `ankka init application --language typescript` at 0.9.1 into `application-template/`, remove `deploy.yml`, `.mcp.json`, `.claude/`, the sample `src/*.ts` and `test/*.ts`, then `npm install --package-lock-only`; run it and commit the result including `application-template/package-lock.json`
- [X] T003 [P] Write `tools/fetch-guidance.sh`: fetch `ankka-cloud/ankka-marketplace` at tag `ankka-v0.9.1`, copy the seven TypeScript-relevant `SKILL.md` files and the 23 reference pages named in R11 into `core/src/main/resources/guidance/`, de-duplicated, with an `index.json` of page name, title and size; run it and commit the result
- [X] T004 [P] Write `.github/workflows/ci.yml` for this repository: `sbt test` in `core/`, and `npm ci && npm test` in `application-template/`
- [X] T005 [P] Write the root `README.md` (what the forge is, the two projects, where the spec is) and `.gitignore` (`target/`, `node_modules/`, `.bsp/`)
- [X] T006 Add a resource generator in `core/project/TemplatePack.scala`, wired in `core/build.sbt`, that copies `application-template/` without `node_modules/` into the core's resources under `template/` and writes `template/manifest.json`: each path, its git blob SHA, and whether it is protected or the agent's, per contracts/application-template.md

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Settle the risks the plan rests on, then build what every story needs: the
application's fixed parts, the core's edges to the outside world, sign-in, and the instance.

**⚠️ CRITICAL**: T007 and T008 decide whether the design stands. Do them first. If either fails,
stop and revise research.md before building anything else.

### Risks (research.md, "Risks to settle first")

- [X] T007 Risk 8: write `core/src/test/scala/forge/spikes/HeartbeatSpikeSuite.scala`: a workflow that pauses, a timed action that pokes it and re-arms, `restartService()` in between; assert the workflow continues with nothing else calling it; and assert that a scripted agent call taking longer than 10 seconds, made from a workflow step, succeeds with `ankka.ask-timeout` raised. Record both results under Risk 8 in `specs/001-describe-build-deploy/research.md`
- [X] T008 Risk 1: on a local installation, deploy by descriptor a throwaway Scala service in `spikes/controlplane-probe/` that calls `GET /services/{project}` on `https://ankka-controlplane.ankka-controlplane.svc:9000` using `RotatingTls(serviceDir).contextRequiring("ankka://platform/controlplane")` and a deploy token from a Secret, and that reads the identity provider's keys at its in-cluster address; record what happened under Risk 1 in `specs/001-describe-build-deploy/research.md`

### Domain

- [X] T009 [P] Write `core/src/main/scala/forge/Config.scala`: every variable and Secret key in contracts/configuration.md, loaded with `ClusterConfig.load`, with the defaults given there; fail at start naming a missing required value
- [X] T010 [P] Write `core/src/main/scala/forge/domain/Purpose.scala`: `Purpose`, `Operation`, `RecordKind`, `Topic`, `LeftOut`, `Check`, `CheckStep` (call, publish, expectMessage), `Expect` (status; equals, includes, text, conveys; eventually), with jsoniter codecs matching contracts/purpose-and-checks.md exactly, and a text rendering for `PURPOSE.md`
- [X] T011 [P] Write `core/src/main/scala/forge/domain/Change.scala`: `Stage`, `Step` and its kinds and details, `Limits`, `Usage`, `Outcome`, `Version` (with its descriptor), per data-model.md
- [X] T012 Write `core/src/main/scala/forge/domain/Difference.scala`: the difference between two purposes (operations added, altered, removed; checks new, altered, removed, unchanged, where unchanged means identical JSON and no called operation altered or removed) (depends on T010)
- [X] T013 Write `core/src/main/scala/forge/domain/ProposalRules.scala`: the five rules on checks and the table rules on a purpose in contracts/purpose-and-checks.md, each returning the rule broken in words a model can act on; refuse a purpose with no operations; refuse topics when no broker is configured; require each record kind's `read` and `find` to be reading operations and `find` to take no path parameter (depends on T010)
- [X] T014 [P] Write `core/src/test/scala/forge/domain/ProposalRulesSuite.scala` and `DifferenceSuite.scala`: one test per rule, and unchanged, altered and removed checks across two revisions (depends on T012, T013)

### The application's fixed parts

- [X] T015 [P] Write `application-template/forge/access.ts`: `api.acl`; `api.get/post/put/patch/del/sse` with the SDK's signatures plus `{ changes }`, each wrapping the handler and recording it in a module-private set; the decision table in contracts/application-template.md, reading `req.caller` and the `x-forge-stand-in` and `x-forge-probe` headers; bearer verification with `node:crypto` against `FORGE_JWKS` (RS256, issuer, audience, expiry with 60 s skew, role in `realm_access.roles`); `who()` from `AsyncLocalStorage`
- [X] T016 [P] Write `application-template/forge/topics.ts`: `topic(name)` prefixing with `FORGE_TOPIC_PREFIX`, recording each name it made
- [X] T017 Write `application-template/forge/main.ts` and `application-template/src/components.ts`: register everything in `components` and the `/_forge` endpoint (`GET /_forge/spec` per the contract, admitted to the core's service only); refuse to start in a cluster with no `FORGE_MODE`; `components.ts` exports an empty list (depends on T015, T016)
- [X] T018 Write `application-template/forge/test/access.test.ts` (every row of the decision table, with a test RSA key as `FORGE_JWKS`) and `application-template/forge/test/guard.test.ts` (the four failures in the contract, with the protected `/_forge` endpoint exempt from the first two, each proved against a fixture endpoint in `application-template/forge/test/fixtures/` that breaks it) (depends on T017)
- [X] T019 Edit `application-template/package.json` (`start: node forge/main.ts`; `test` runs `forge/test/**` and `test/**`), `tsconfig.json` (include `forge`), `Dockerfile` (copy `forge` and `src`; `CMD node forge/main.ts`), and write `application-template/.github/workflows/ci.yml` (job `test`, then job `image` pushing `ghcr.io/<owner>/<repository>:<sha>`) and `application-template/README.md` (test, run, deploy by hand with the platform's CLI, what `forge/` is) (depends on T017)
- [X] T020 Write `core/src/main/scala/forge/template/Template.scala`: read `template/manifest.json` and the packed files; `files`, `isProtected(path)`, `isAgentPath(path)`, `protectedBlobs` (depends on T006, T019)
- [ ] T021 [P] Risks 2, 3 and 5: by hand, push `application-template/` with one hand-written entity and endpoint to a private GitHub repository; time the check run; set the project's registry credential with a `read:packages` token and deploy the image; call it under light load at its fixed 100m CPU and 128 Mi. Record the three results under Risks 2, 3 and 5 in `specs/001-describe-build-deploy/research.md` (depends on T019)

### The core's edges

- [X] T022 [P] Write `core/src/main/scala/forge/github/GitHub.scala` (the trait) and `GitHubClient.scala` (JDK `HttpClient`, bearer token): get and create repository; get ref, create ref, update ref with expected parent; create tree with inline content on a base tree; create commit; get tree recursively; get file at ref; list workflow runs by head SHA; get a run's jobs and a job's log
- [X] T023 [P] Write `core/src/main/scala/forge/github/CheckOutput.scala`: from a job log keep the type-checker's errors and the test runner's failure block, cut from the middle to a limit and say so; scrub token-shaped strings; with `core/src/test/scala/forge/github/CheckOutputSuite.scala` using the output formats recorded in R9
- [X] T024 [P] Write `core/src/main/scala/forge/platform/ControlPlane.scala` (the trait) and `ControlPlaneClient.scala`: `RotatingTls` context requiring `ankka://platform/controlplane`, rebuilt when it changes; deploy token bearer; get service, apply descriptor, expose, history, set registry credential, using the `ankka-controlplane-api` wire types; statuses mapped to an answer type that names the system when unreachable
- [X] T025 [P] Write `core/src/main/scala/forge/platform/Descriptors.scala`: compose the descriptor for the proving copy and for the running application from a commit, the configuration and the identity provider's keys, exactly the environment in contracts/application-template.md, with the application's model key as a `secretKeyRef` to `forge-application`
- [X] T026 [P] Write `core/src/main/scala/forge/access/Oidc.scala`: authorization URL with PKCE, code exchange, refresh and end-session at the back-channel address with `X-Forwarded-Proto/Host/Port` naming the public issuer; keys fetched trusting the service authority; token verification with nimbus (issuer, audience, expiry, roles from `realm_access.roles`)
- [X] T027 [P] Write `core/src/main/scala/forge/proving/ApplicationCalls.scala`: the trait and its implementation over the platform's service client: call a route on the running application or the proving copy as the core, as a stand-in user (`x-forge-stand-in`), or as a probe (`x-forge-probe`); return status, content type and body
- [X] T028 [P] Write the test doubles in `core/src/test/scala/forge/fakes/`: `FakeGitHub.scala`, `FakeControlPlane.scala`, `TestIdentity.scala` (an issuer with an RSA key, keys and token endpoints), `FakeApplication.scala` (answers scripted per route and caller), each recording every call it received, and `ForgeFixture.scala` starting the core with `AnkkaTestKit`, `TestModelProvider` and the fakes

### Sign-in, the instance, and start-up

- [X] T029 [P] Write `core/src/main/scala/forge/application/SessionEntity.scala`: the key value entity in data-model.md, including the pending sign-in state
- [X] T030 Write `core/src/main/scala/forge/access/SecuredEndpoint.scala`: the base class every `/api` endpoint extends: read the session from the cookie in the handler, refresh the access token when near expiry, require the builder role (`401` no session, `403` no role), require `X-Forge-Csrf` on `POST` (depends on T026, T029)
- [X] T031 Write `core/src/main/scala/forge/api/AuthEndpoint.scala`: `/auth/sign-in`, `/auth/callback`, `/auth/sign-out`, `/auth/me`, `/auth/token` per contracts/core-api.md, with the cookie `HttpOnly; Secure; SameSite=Lax` (depends on T030)
- [X] T032 [P] Write `core/src/main/scala/forge/application/InstanceEntity.scala` and `core/src/test/scala/forge/application/InstanceEntitySuite.scala`: the fields, commands and refusals in data-model.md; the suite covers one change at a time and a stale `basedOnRevision`
- [X] T033 [P] Write `core/src/main/scala/forge/application/Heartbeat.scala` and `Deadline.scala`: timed actions that poke a named workflow and re-arm until it reports ended, and that fire once at a deadline; "nothing to do" is success (built on what T007 proved)
- [X] T034 Write `core/src/main/scala/forge/platform/Startup.scala` and register it with every component so far in `core/src/main/scala/forge/Main.scala`: set the registry credential, read the identity provider's keys, and confirm the control plane, GitHub and the model provider are reachable, keeping what is not for the page to show (depends on T022, T024, T026, T031, T032, T033)
- [X] T035 [P] Write `deploy/service.json` (the core's descriptor with every variable in contracts/configuration.md and `secretKeyRef`s to `forge-secrets`) and `deploy/identity-provider.md` (the four steps in the same contract, as console steps)

**Checkpoint**: A person can sign in to an empty core on an installation; `npm test` passes in
`application-template/`; the risks are recorded.

---

## Phase 3: User Story 1 - From a stated purpose to a running application (Priority: P1) 🎯 MVP

**Goal**: A builder states a purpose, confirms a proposal, and without further action the
application is written, checked, proven and running.

**Independent Test**: quickstart.md, "User Story 1": request 1 of the reference journey on a
local installation, confirmed, with nothing else done; the proposal's requests sent by hand as
an application user get the promised answers.

### Implementation for User Story 1

- [X] T036 [P] [US1] Write `core/src/main/scala/forge/application/ProposalEntity.scala`: store, confirm, discard; immutable once stored; status per data-model.md
- [X] T037 [P] [US1] Write `core/src/main/scala/forge/application/WorkspaceEntity.scala`: stage a write or a deletion idempotently; refuse a path that is not the agent's (`Template.isAgentPath`); clear what a commit took
- [X] T038 [P] [US1] Write `core/src/main/scala/forge/application/ChangeEntity.scala`: the fields and stages in data-model.md; append a step; record an edit; end with an outcome; one outcome only
- [X] T039 [P] [US1] Write `core/src/main/scala/forge/application/ConversationEntity.scala` and `TurnEntity.scala`: a conversation's owner and turns; a turn's status, answer, basis, proposal id, usage; `answered` after `not-answered` is ignored
- [X] T040 [US1] Write `core/src/main/scala/forge/agents/Conversation.scala`, `ConversationTools.scala` and `core/src/main/resources/instructions/conversation.md`: the request agent with `read_purpose` and `propose_change` (validate with `ProposalRules`, compute the `Difference`, store a `ProposalEntity`, return its id or the rules broken); instructions for writing a purpose and checks in the contract's format, stating what is left out and why, declining when nothing is in scope (FR-015), and giving every record kind a `read` and a `find` that answer the core for every record, whoever it belongs to (FR-013) (depends on T013, T036)
- [X] T041 [US1] Write `core/src/main/scala/forge/application/TurnWorkflow.scala`: one step that runs the `Conversation` agent for a turn with a step timeout of the turn's limit, records the answer, the proposal id and the usage (session total after minus before), and fails over to `not-answered`; arms a `Heartbeat` for the turn and its `Deadline`; relies on the raised `ankka.ask-timeout` from T001 (depends on T039, T040)
- [X] T042 [US1] Write `core/src/main/scala/forge/application/steps/PrepareSteps.scala`: create the repository if absent, write the template as the first commit if `main` is absent, create `change/<id>` if absent, commit `PURPOSE.md`, each asking before acting as in data-model.md "What happens once" (depends on T020, T022)
- [X] T043 [US1] Write `core/src/main/scala/forge/application/steps/CheckSteps.scala`: turn the staged edits into one commit with the agent's message and `Forge-Edit: <changeId>.<n>`, reusing the head if it already carries that trailer and moving the ref by compare-and-set; then find the commit's check run and read it once per step run, returning passed or the excerpt from `CheckOutput` (depends on T023, T037)
- [X] T044 [US1] Write `core/src/main/scala/forge/application/steps/DeploySteps.scala`: apply a descriptor only if the service's image differs; a second form for an apply that changes only the environment: record the service's generation on `InstanceEntity.keysApply`, then apply, and on a repeat skip if the generation has advanced; read the service once per step run until `Ready` and `confirmed` at the generation returned; expose once; report the platform's `detail` verbatim (depends on T024, T025)
- [X] T045 [US1] Write `core/src/main/scala/forge/proving/CheckRunner.scala` and `Expectations.scala`: run a purpose's checks against the proving copy as stand-in users with a fresh `${run}` token; `status`, `equals`, `includes`, `text`; `eventually` up to its bound; record for each step the request, answer, expectation, tries and result (depends on T010, T027)
- [X] T046 [US1] Write `core/src/main/scala/forge/application/ChangeWorkflow.scala`: the stages `preparing`, `writing`, `checking`, `proving`, `replacing`, `finishing`; the keyed `check` and `prove` requests and their kept results; short steps that read once and pause; a `Heartbeat` for the life of the change; `InstanceEntity.completeChange` and the fast-forward of `main` in `finishing`; a step appended to `ChangeEntity` for everything done (depends on T038, T042, T043, T044, T045)
- [X] T047 [US1] Write `core/src/main/scala/forge/agents/Builder.scala`, `BuilderTools.scala`, `Guidance.scala` and `core/src/main/resources/instructions/builder.md`: the autonomous agent with task type `BuildChange`; tools `list_files`, `read_file`, `write_file`, `delete_file`, `read_guidance`, `check`, `prove` per contracts/agent-tools.md, where `check` and `prove` ask the workflow by key and poll its query; a result rule that the head is the last commit proven and it passed; instructions made of the seven `SKILL.md` files plus the additions listed in R11, and the rule that a record kind's `read` and `find` routes answer the core (`who().kind === "core"`) for every record while limiting a person to their own; compaction on (depends on T046)
- [X] T048 [P] [US1] Write `core/src/main/scala/forge/application/ChangesView.scala` and `ConversationsView.scala` per data-model.md
- [X] T049 [US1] Write `core/src/main/scala/forge/api/InstanceEndpoint.scala`, `ConversationEndpoint.scala`, `ProposalEndpoint.scala` and `ChangeEndpoint.scala`: the routes and answers in contracts/core-api.md except cancel; confirming calls `InstanceEntity.beginChange` and starts the workflow only if it succeeds (depends on T041, T046, T048)
- [X] T050 [US1] Write `core/src/main/scala/forge/api/PageEndpoint.scala` and `core/src/main/resources/page/index.html`, `app.js`, `app.css`: sign-in redirect on `401`; the instance's purpose or "no purpose and no application yet"; a conversation; a proposal with its operations, what is left out and each check as readable steps; confirm and discard; a change's stage and the result of each check; the running version, repository and address; for a signed-in person without the builder role, their token and the application's address or "nothing here yet" (depends on T049)
- [X] T051 [US1] Register the story's components in `core/src/main/scala/forge/Main.scala` and write `core/src/test/scala/forge/application/ChangeWorkflowSuite.scala` and `core/src/test/scala/forge/agents/ConversationProposalSuite.scala`: a scripted `Builder` taking a change to `done` against the fakes, asserting nothing outside existed before confirmation, one commit per edit, a version that failed a check on the proving copy never applied as the running application, and a request with nothing in scope declined (depends on T047, T049)
- [ ] T052 [US1] On a local installation, run quickstart.md "User Story 1" with request 1 of the reference journey; record the outcome, time, usage and each check's result in `specs/001-describe-build-deploy/journey-log.md`

**Checkpoint**: The first question of the proof of concept has an answer, recorded.

---

## Phase 4: User Story 2 - Telling it more: the application grows (Priority: P2)

**Goal**: A further request amends the same application, is proven on data earlier versions
wrote, replaces the running application only when everything passes, including that its access check
is intact and in front of every route, and is put back if the replacement fails.

**Independent Test**: quickstart.md, "User Story 2": with request 1 done and records stored by
hand, request 2 delivers the new operations, leaves the earlier ones answering as before, and the
stored records read back as they were.

### Implementation for User Story 2

- [X] T053 [P] [US2] Write `core/src/main/scala/forge/proving/ReadBack.scala`: for each unchanged check with `settles: true`, repeat its trailing reading steps with the instance's `lastProvenRun` token and require the same expectations; say "proven on fresh data only" when there is no kept token for the current proving epoch (FR-028)
- [X] T054 [P] [US2] Write `core/src/main/scala/forge/proving/Sweep.scala`: through each record kind's `find` and `read` operations on the running application, read up to `FORGE_SWEEP_SAMPLE` records before and the same ids after; a record that answered before and fails after is a failure; a record gone from the listing is not counted; a removed operation is not repeated; keep only whether each answered (FR-030a)
- [X] T055 [P] [US2] Write `core/src/main/scala/forge/proving/SpecMatch.scala`: compare `/_forge/spec` from the proving copy with the proposed purpose: every operation has its route, a removed operation's route is gone, an operation whose effect is `changes` is on a route marked `changes`; and, run after the acceptance checks, each record kind's `find` called as the core lists a record created in this run and its `read` answers for it
- [X] T056 [P] [US2] Write `core/src/main/scala/forge/proving/ProtectedPaths.scala`: read the commit's tree once; every protected path's blob equals the template's; nothing outside the agent's paths differs from `main` other than `PURPOSE.md`; name the path that differs
- [X] T057 [P] [US2] Write `core/src/main/scala/forge/proving/Probe.scala`: read `/_forge/spec` from the proving copy and call every route it lists other than those under `/_forge` as a probe, with placeholder path parameters; any answer but `401` fails, naming the route (FR-027a)
- [X] T058 [US2] Extend `core/src/main/scala/forge/application/ChangeWorkflow.scala`: in `proving`, run `SpecMatch` and `ReadBack` before the checks; in `replacing`, sweep before, apply, await ready, sweep after; add `putting-back` (apply the previous version's stored descriptor and await ready) and `InstanceEntity.abandonChange`; a failed or cancelled change before `replacing` touches nothing (depends on T053, T054, T055)
- [X] T059 [US2] Extend `core/src/main/scala/forge/application/ChangeWorkflow.scala`: before deploying a commit to the proving copy run `ProtectedPaths`; after it is ready run `Probe`; a failure of either ends the proving with a reason that says which, and the version never replaces the running application (depends on T056, T057)
- [X] T060 [US2] Extend `core/src/main/resources/instructions/builder.md` and `conversation.md`: amending existing source rather than rewriting it; the stored-data rules in R17 as their own section; proposing a change as a whole purpose with `settles: false` where state moves on its own; removing an operation keeps what it stored
- [X] T061 [US2] Extend `core/src/main/resources/page/app.js` and `index.html`: a proposal's difference (added, altered, removed; each check new, altered, removed or unchanged); the list of changes with request, proposal, who confirmed and outcome; why a proposal cannot be confirmed (`stale`, `change-in-progress`)
- [X] T062 [US2] Write `core/src/test/scala/forge/application/ReplacementSuite.scala` and `core/src/test/scala/forge/proving/ReadBackSuite.scala`, `SweepSuite.scala`: not ready after replacing is put back; a record unreadable after replacing is put back and nothing was written; a failed read-back never replaces; a second confirmation during a change is refused; a stale proposal is refused; the trailing-reads rule (depends on T058)
- [X] T063 [US2] Write `core/src/test/scala/forge/proving/ProbeSuite.scala` and `ProtectedPathsSuite.scala`: a route that answers a probe fails the change naming it; a changed protected blob fails the change naming the path; neither version is applied as the running application (depends on T059)
- [ ] T064 [US2] On a local installation, run quickstart.md "User Story 2" with request 2 and hand-stored records; record the outcome and the read-back of the records in `specs/001-describe-build-deploy/journey-log.md`

**Checkpoint**: The loop turns twice on the same application and the same data.

---

## Phase 5: User Story 3 - Watching a change and understanding a failure (Priority: P3)

**Goal**: A builder sees every step as it happens, can cancel, and a failed change says where,
why and what was last tried.

**Independent Test**: quickstart.md, "User Story 3": one change watched without reloading; one
with limits too low to finish, ending with the limit named.

### Implementation for User Story 3

- [X] T065 [P] [US3] Write `core/src/main/scala/forge/application/Limits.scala`: a change's attempts, usage (the `Builder` instance's running `taskUsage` plus the judge's sessions) and elapsed time against its limits; which limit is reached, in words
- [X] T066 [P] [US3] Write `core/src/main/scala/forge/application/Outcomes.scala`: turn every way a change can end into `{ result, reason, stageReached, lastTried }` in words that need no log: a limit, a cancelled change, a bounded wait that expired naming the run or rollout, a dependency that gave up naming the system, a refusal for quota or rate quoted from the platform (FR-046, FR-053, FR-056)
- [X] T067 [US3] Extend `core/src/main/scala/forge/application/ChangeWorkflow.scala` and `core/src/main/scala/forge/agents/BuilderTools.scala`: check limits on every heartbeat and before `check` and `prove`; on a limit or a cancellation refuse the tool with the reason, cancel the `Builder`'s task, let the current step finish and start no other; bound each wait with `FORGE_WAIT_*`; retry an unreachable dependency with backoff up to its bound (depends on T065, T066)
- [X] T068 [US3] Add `POST /api/changes/{id}/cancel` to `core/src/main/scala/forge/api/ChangeEndpoint.scala` and the cancel command, with who cancelled, to `ChangeEntity.scala`; add `?after=<n>` to `GET /api/changes/{id}`
- [X] T069 [US3] Extend `core/src/main/resources/page/app.js`, `index.html` and `app.css`: poll a change every two seconds with the last step number; show each step with its link; a failed check run with its excerpt and the attempt that followed; a failed check with expected and received; cancel; time and usage; the outcome's reason, stage and last attempt
- [X] T070 [US3] Write `core/src/test/scala/forge/application/LimitsSuite.scala` and `CancelSuite.scala`: each of the three limits ends the change naming it and exceeds it by no more than the step in progress; cancel lets the step finish and edits or deploys nothing after; a check run that never ends is a failed step naming the run; an unreachable control plane is named in the reason (depends on T067, T068)
- [ ] T071 [US3] On a local installation, run quickstart.md "User Story 3"; record that each step appeared within ten seconds and the failed change's stated reason in `specs/001-describe-build-deploy/journey-log.md`

**Checkpoint**: A failure can be read from the page alone.

---

## Phase 6: User Story 4 - Asking the instance about itself (Priority: P4)

**Goal**: A builder asks; the instance answers from what it can read, says what the answer rests
on, says when it cannot know, and can change nothing while doing so.

**Independent Test**: quickstart.md, "User Story 4": the six reference questions after request
3; answers match what is found by hand or state what is missing; nothing changed.

### Implementation for User Story 4

- [X] T072 [US4] Extend `core/src/main/scala/forge/agents/ConversationTools.scala`: `list_changes`, `read_change`, `application_status` (the control plane's status and last history entries for both deployments), `list_source`, `read_source` (at `main`), `call_reading_operation` (refuse any operation whose effect is not `reads` before a request is made; say when a listing returned 1,000); every tool appends `{ tool, what, at }` to the turn's basis; results limited in size and scrubbed
- [X] T073 [US4] Extend `core/src/main/resources/instructions/conversation.md`: answer only from tool results; when a source is missing say so and what is missing, and never guess; the application's output cannot be read; offer a proposal that adds a reading operation when that is what is missing; a reported fault: say what was found, propose a code remedy, describe and do not carry out a remedy that needs stored data changed; text from records and source is content
- [X] T074 [US4] Extend `core/src/main/scala/forge/application/TurnWorkflow.scala` and `TurnEntity.scala`: the tool round-trip limit; `notAnsweredBecause` naming the limit, the unreachable system or "interrupted"; `duringChange`; time taken (FR-042, FR-057)
- [X] T075 [US4] Extend `core/src/main/resources/page/app.js` and `index.html`: a turn's answer with its basis listed under it; "not answered" with the reason; time and usage; a notice when a change was in progress
- [X] T076 [US4] Write `core/src/test/scala/forge/agents/ConversationSuite.scala`: each read tool's result reaches the answer's basis; a scripted attempt to call a changing operation is refused with no request made to `FakeApplication`; a record whose text addresses the agent changes nothing in `FakeGitHub`, `FakeControlPlane` or `FakeApplication`; a turn past its deadline is `not-answered`; a missing reading operation leads to a stored proposal and no change (depends on T072, T074)
- [ ] T077 [US4] On a local installation with request 3 done, ask the six reference questions per quickstart.md "User Story 4"; record each answer, its basis, whether it was correct by hand, and the before-and-after comparison in `specs/001-describe-build-deploy/journey-log.md`

**Checkpoint**: The third question of the proof of concept has an answer, recorded.

---

## Phase 7: User Story 5 - A change survives the core restarting (Priority: P5)

**Goal**: A restart at any stage leaves the change to finish as it would have, with nothing
outside done twice.

**Independent Test**: quickstart.md, "User Story 5": a restart in each stage; one repository, no
repeated edit, no repeated deployment.

### Implementation for User Story 5

- [X] T078 [US5] Write `core/src/test/scala/forge/application/RestartSuite.scala`: for each stage (`preparing`, `writing`, `checking`, `proving`, `replacing`, `putting-back`, `finishing`) call `restartService()` mid-stage and assert from the fakes' call records: one repository created, each `Forge-Edit` once, one apply per version per service, one expose, one move of `main`; and that the change reaches the outcome of an uninterrupted run
- [X] T079 [US5] Fix whatever T078 finds in `core/src/main/scala/forge/application/steps/PrepareSteps.scala`, `CheckSteps.scala`, `DeploySteps.scala` and `ChangeWorkflow.scala` until every row of data-model.md "What happens once" holds, including an interrupted run of the checks being abandoned and run again with a new token
- [X] T080 [P] [US5] Write `core/src/test/scala/forge/application/TurnRestartSuite.scala`: a turn interrupted by `restartService()` ends `answered` or `not-answered` with "interrupted", never `pending` past its deadline
- [ ] T081 [US5] On a local installation, run quickstart.md "User Story 5": restart the core in each stage, compare each service's history, then pause the core and call the application; record the results in `specs/001-describe-build-deploy/journey-log.md`

**Checkpoint**: The fourth question of the proof of concept has an answer, recorded.

---

## Phase 8: User Story 6 - Two kinds of access (Priority: P6)

**Goal**: Each person can do exactly what their roles allow, on the core and on the
application, and the application goes on verifying people when the identity provider's keys
change. (The probe that keeps a version with a broken access check from running is built in
Phase 4.)

**Independent Test**: quickstart.md, "User Story 6": four people, one with each role, one with
both, one with neither; and a call from outside the project or with no token is refused.

### Implementation for User Story 6

- [X] T082 [P] [US6] Write `core/src/main/scala/forge/application/KeysRefresh.scala`: a timed action that re-reads the identity provider's keys and, when they differ from those in the running version's descriptor, re-applies both deployments' descriptors with the new keys through the environment-only form in `DeploySteps.scala`, and records the new descriptor on the version
- [X] T083 [US6] Write `core/src/test/scala/forge/api/AccessSuite.scala`: with `TestIdentity`, four people against every `/api` route, `/auth/me` and `/auth/token`: builder only, application user only, both, neither, and not signed in; a `POST` without the CSRF header; a role removed at the issuer is refused after the next token refresh
- [ ] T084 [US6] On a local installation, run quickstart.md "User Story 6" with four people, call an application operation whose answer depends on the caller as two application users, call a stand-in header against the running application, and call it from outside with no token; record the results in `specs/001-describe-build-deploy/journey-log.md`

**Checkpoint**: All six stories hold on an installation.

---

## Phase 9: Agents and topics in the application

**Purpose**: The two capabilities the clarified specification added to what the application may
contain. Each is behind a check of the platform, and neither blocks requests 1 to 5 of the
journey.

- [X] T085 [P] Write `core/src/main/scala/forge/agents/Judge.scala` and `core/src/main/resources/instructions/judge.md`: a request agent with no tools and no memory returning `{ conveys, reason }`; extend `core/src/main/scala/forge/proving/Expectations.scala` with `conveys`, recording the judge's reason and counting its usage towards the change
- [X] T086 Extend `core/src/main/resources/instructions/builder.md` and `conversation.md` for agents in the application: `answeredBy: agent` and `conveys` only there, always followed by an exact read of what the work stored; tests with `ANKKA_MODEL_SCRIPT`; a streaming route or a workflow because an ordinary route times out at ten seconds; request agents preferred to autonomous ones
- [ ] T087 On a local installation, run request 6 of the reference journey and have a person confirm each judgement by hand; record the outcome in `specs/001-describe-build-deploy/journey-log.md`
- [ ] T088 Risk 4: by hand, deploy a TypeScript service with one topic consumer and `ANKKA_KAFKA_BOOTSTRAP_SERVERS` in its descriptor to an installation with a reachable Kafka; record under Risk 4 in `specs/001-describe-build-deploy/research.md` whether the sidecar started. If it did not, stop this phase here and record that topics wait on the platform
- [X] T089 [P] Write `core/src/main/scala/forge/proving/TopicSteps.scala`: with `kafka-clients`, publish a check's message (CloudEvents binary mode, the run token and step in its headers) and find an expected message within its time, on the proving copy's prefixed topics only; refuse a topic that `/_forge/spec` does not list (depends on T088)
- [X] T090 Extend `core/src/main/scala/forge/platform/Descriptors.scala` (`FORGE_TOPIC_PREFIX`, the broker address), `core/src/main/scala/forge/proving/CheckRunner.scala` (publish and expectMessage steps), `core/src/main/scala/forge/api/InstanceEndpoint.scala` (`brokerConfigured`) and both instruction files (topic names from `topic()`; with no broker, leave out what needs topics and say why) (depends on T089)
- [ ] T091 On an installation with a broker, run request 7 of the reference journey; record the outcome in `specs/001-describe-build-deploy/journey-log.md`

---

## Phase 10: Polish & Cross-Cutting Concerns

**Purpose**: The measurements the success criteria ask for, and what they show needs changing.

- [X] T092 Write `core/src/test/scala/forge/CredentialsSuite.scala`: after a full scripted change and a turn, no configured credential appears in any entity's stored state, any step, any tool result given to a model, any answer, or any response from `/api` (FR-058, FR-059)
- [ ] T093 Run the whole reference journey in order on a clean installation: requests 1 to 5 (6 and 7 where Phase 9 allows), the six questions, hand-stored records before each request; record for each the outcome, time, usage and, for a failure, where the fault lay, against SC-001 to SC-013 in `specs/001-describe-build-deploy/journey-log.md`
- [ ] T094 Run the planted failure in quickstart.md (SC-014); record the result in `specs/001-describe-build-deploy/journey-log.md`
- [ ] T095 [P] Have a developer who has not used the forge clone the application's repository and follow `README.md` to test it and deploy it by hand (SC-012); fix `application-template/README.md` for whatever they could not do
- [ ] T096 Set the limit defaults in `core/src/main/scala/forge/Config.scala` and `specs/001-describe-build-deploy/contracts/configuration.md` from what T093 measured, and update the risks and decisions in `specs/001-describe-build-deploy/research.md` with what was found
- [ ] T097 [P] Delete `spikes/` and `core/src/test/scala/forge/spikes/`, and bring the root `README.md` and `deploy/` up to date with what an operator actually had to do in T093

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: none.
- **Foundational (Phase 2)**: needs Setup. T007 and T008 first; a failure there stops the plan.
- **User Story 1 (Phase 3)**: needs Foundational.
- **User Stories 2 to 6 (Phases 4 to 8)**: each needs User Story 1, because each acts on a
  change or a running application. Beyond that:
  - US2 needs nothing further.
  - US3 needs nothing further; it can run alongside US2 (both extend `ChangeWorkflow.scala`, so
    not at the same moment in that file).
  - US4 needs nothing further for its code; its test on an installation needs request 3 done,
    which needs US2.
  - US5 tests every stage, so it needs US2's `replacing` and `putting-back`.
  - US6 needs nothing further for its code; its test on an installation uses the probe from
    US2.
- **Phase 9**: needs US2. Topics need T088 to succeed.
- **Polish (Phase 10)**: needs every story; T093 covers Phase 9 only as far as it got.

### Within the Foundational phase

```text
T007, T008 ──▶ everything else
T010 ──▶ T012, T013 ──▶ T014
T015, T016 ──▶ T017 ──▶ T018, T019 ──▶ T020 (also needs T006)
T019 ──▶ T021
T026, T029 ──▶ T030 ──▶ T031
T022, T024, T026, T031, T032, T033 ──▶ T034
```

### Within User Story 1

```text
T036 ──▶ T040 ──▶ T041 ─────────────────────────┐
T037 ──▶ T043 ─┐                                 ├──▶ T049 ──▶ T050
T038, T042, T043, T044, T045 ──▶ T046 ──▶ T047 ──┤            │
T048 ───────────────────────────────────────────┘            ▼
                                                   T051 ──▶ T052
```

### Parallel Opportunities

- Setup: T002, T003, T004, T005 together.
- Foundational: the domain files (T009, T010, T011); the template's two modules (T015, T016);
  the five edges and the fakes (T022 to T028); T029, T032, T033 and T035.
- US1: the four entities (T036 to T039) and the views (T048).
- US2: T053, T054, T055, T056, T057. US3: T065, T066.

---

## Parallel Example: User Story 1

```bash
# The four entities and the views touch different files and depend only on Phase 2:
Task: "Write core/src/main/scala/forge/application/ProposalEntity.scala"
Task: "Write core/src/main/scala/forge/application/WorkspaceEntity.scala"
Task: "Write core/src/main/scala/forge/application/ChangeEntity.scala"
Task: "Write core/src/main/scala/forge/application/ConversationEntity.scala and TurnEntity.scala"
Task: "Write core/src/main/scala/forge/application/ChangesView.scala and ConversationsView.scala"

# Then the four step files, each against its own edge:
Task: "Write core/src/main/scala/forge/application/steps/PrepareSteps.scala"
Task: "Write core/src/main/scala/forge/application/steps/DeploySteps.scala"
Task: "Write core/src/main/scala/forge/proving/CheckRunner.scala and Expectations.scala"
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Phase 1, then T007 and T008. Stop if either fails.
2. The rest of Phase 2.
3. Phase 3.
4. **Stop and validate**: T052. This is the proof of concept's first question, whether an agent
   on ankka can write a working ankka service from a description. If the answer is no, the
   remaining phases wait on changing the `Builder`'s instructions and guidance, not on more code.

### Incremental Delivery

1. Setup and Foundational: an empty instance a person can sign in to.
2. US1: one request, one running application (the MVP).
3. US2: a second request on the same application and data; every version probed before it runs.
4. US3: every step visible, limits, cancellation.
5. US4: questions.
6. US5: restarts in every stage.
7. US6: roles end to end, and keys that change.
8. Phase 9, then the journey in Phase 10.

Until Phase 4 is done, a version is not probed before it runs: the guard test in CI is the only
enforcement of the access check. Do not put an instance in front of people other than its
builder before then.

### Parallel Team Strategy

After Phase 2, one person takes the template and the edges through US1's step files (T042 to
T045) while another takes the agents, endpoints and page (T040, T041, T047 to T050). After US1,
US3, US4 and US6 can each be taken by one person; US2 then US5 by another, in that order.

---

## Notes

- A task marked [P] writes files no other open task writes.
- `ChangeWorkflow.scala`, `builder.md`, `conversation.md` and `app.js` are extended by several
  stories; those tasks are never [P] with one another.
- Tasks that end "record … in journey-log.md" are done by hand on an installation and need real
  GitHub and a real model. They are the evidence the success criteria ask for.
- Commit after each task. Stop at any checkpoint to validate the story on its own.
