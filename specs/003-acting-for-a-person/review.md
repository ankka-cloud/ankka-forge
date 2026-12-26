# Review: Acting for a person (003), `main...HEAD` at cf83c0a

**Verdict:** Approve with comments. Nothing blocks; the four should-fix items are expected before merge, or answered with a reason.

**What it does:** Lets a program the operator lists (`FORGE_ACTORS`) call the core's API with a builder's own token, records that program and its reference beside the person on every act, and offers a change's stages, steps and outcome as server-sent events.

**Should it exist:** yes. The page's session is the only way in today, and a program acting for a person needs both admission and an honest record. The change reuses the existing token verifier and entities, adds no dependency, and is closed by default.

**Read:** in full: every changed file under `core/src/main` and `core/src/test`, `docs/`, `deploy/identity-provider.md`, `features/`, `GLOSSARY.md`, and the spec's `spec.md`, `plan.md`, `tasks.md`, `research.md`, `data-model.md`, `quickstart.md` and contracts. Not reviewed line by line: `plugin/skills/**` (rendered from `docs/`; `docs check` passes), `checklists/requirements.md`, `.specify/feature.json`. Opened outside the diff: `Sessions.scala`, `AuthEndpoint.scala`, `InstanceEntity.beginChange`, the preparing, writing, replacing and ending steps of `ChangeWorkflow.scala`, `docs/reference/limitations.md`. Not reviewed: ankka-http's own handling of a long-lived response, and the gateway's.

**Size:** 52 files, +2759 -113 hand-written lines, of which +309 -75 are production code; the rest is tests, specification and documentation. No split asked for: the commits already separate configuration, access, record, stream and documentation, and each can be read alone.

## Should fix

- `core/src/main/scala/forge/application/ChangeWorkflow.scala:266` and `:489` — issue (non-blocking): a change cancelled through an actor still ends with the reason `cancelled by Carol`, with no actor. FR-016 says an act is shown with the actor and the reference wherever the person is shown for it. That reason is the outcome on the page, the outcome in the list of changes, the stream's `outcome` event, and what the Conversation agent reads. In the list and to a follower nothing else says who cancelled, so there it reads as if Carol cancelled at the page.
  Suggestion: use the wording that already exists, in both places: `s"cancelled by ${c.by}${c.acting.fold("")(_.words)}"`, and assert the outcome's reason in "a change cancelled through an actor names the actor and the reference".
  Resolved: both places use `CancelRequest.reason`, which names the actor and the reference; asserted in the scenario's test, 6934ca1

- `core/src/main/scala/forge/api/ForgeApi.scala:225` — issue (non-blocking): following a change straight after confirming it can answer `404 no such change`. Confirming answers `201` once the workflow is started, but the record is begun by the workflow's first step (`prepare`). `ChangeStreamSuite.scala:172` waits for exactly this. Confirm-then-follow is an actor's main path (SC-001, User Story 3), and neither the contract nor `docs/reference/core-api.md` says that this `404` can be temporary. `GET /api/changes/{id}` has the same gap already; how often it is hit needs a run to show.
  Suggestion: treat a change the instance has in progress as existing, and let the stream wait for its record (`ChangeStream` would send nothing while `id` is empty). At the least, document the `404` as one to retry just after confirming.
  Resolved: a change the instance has in progress can be followed at once and the stream waits for its record; tested both ways; the older route's brief `404` is documented, 24530be

- `core/src/main/scala/forge/access/Callers.scala:46-48` and `access/Oidc.scala:109` — issue (non-blocking): the reason a token was refused is lost everywhere. The caller gets `the token was refused` for an expired token, a wrong audience and a bad signature alike, and nothing is logged. FR-008 asks for a refusal that says why in words that need no log. The likeliest set-up mistake, an actor's client without the `ankka-forge` scope, looks the same as an expired token. `verifyAccessToken` also serves sign-in (`AuthEndpoint.scala:58`) and session refresh, so those lose their detail too.
  Suggestion: map the failure to a few fixed words (`the token has expired`, `the token is not for this instance`, else `the token was refused`), which repeat nothing from the token, and update the contract and the table in `docs/reference/core-api.md`. If one answer for all is deliberate, log the category at the core.
  Resolved: the person chose to change the contract; expired and wrong audience each say so, 09c6b87 and 3a19b73

- `core/src/main/resources/page/app.js:186` — issue (non-blocking): the fallback for a turn that cannot be drawn still shows `${t.askedByName}: ${t.text}` without the actor, so FR-016 is missed there.
  Suggestion: `${t.askedByName}${through(t.acting)}: …`. While there, look at the "through" line once in a browser: `quickstart.md` says plainly that nobody has.
  Resolved: the fallback names the actor, 6934ca1; the page was then looked at in headless Chrome, 3a19b73

## Nits

- `core/src/test/scala/forge/api/ActorAccessSuite.scala:50` — nitpick (non-blocking): `clue(fault)` as a statement on its own adds nothing to a failure message, because munit reports clues only from inside an `assert`. A failing row would not say which fault it was. T008 asked for one test per row, named for the fault; registering the four in a loop gives that.
  Resolved: one test per row, named for the fault, 09c6b87
- `core/src/main/scala/forge/agents/Conversation.scala:122` and `:137` — nitpick (non-blocking): the actor and the reference are now in what the Conversation agent reads, and no test covers it.
  Left: nit; the words themselves are tested in `ActingSuite`, 6934ca1
- `docs/reference/configuration.md:56` — nitpick (non-blocking): the `FORGE_ACTORS` row does not say what a valid entry looks like, or that a bad one stops the core at start. The contract says both.
  Resolved: the row says both, 3a19b73

## Questions

- `core/src/main/scala/forge/api/ChangeStream.scala:40` — question: a token is admitted for 60 seconds past its `exp` (the verifier's skew), but the stream is held only until `exp`. In that minute a follower gets a `200` that ends at once with no event, and one that follows again immediately will loop until the `401`. Ending there is what FR-022 asks. Is refusing an already expired token on this route, or a line in the documentation, worth it?
  Answered: yes, it was worth refusing; the route answers `401 the token has expired`, with a test, 24530be
- `docs/deploy/identity-provider.md:64` — question: a client's own service-account token also carries `azp`, and a `sub`. If an operator grants that service account the builder role, the program is admitted with no person present, which FR-025 rules out. Should the page say never to grant it, or to leave service accounts off for an actor's client?
  Answered: yes; both pages say to leave service accounts off and never give one the builder role, 3a19b73
- `core/src/main/scala/forge/application/Acting.scala:11` — thought: the reference is stripped only at its ends, so it may hold line breaks, and `words` places it inside the line-based text the Conversation agent reads. A builder's request can already do the same, so this adds little; collapsing white space in `words` alone would close it and leave the record as given.
  Answered: agreed; `words` collapses white space and the record keeps the reference as given, 6934ca1

## Praise

- `core/src/main/scala/forge/access/Callers.scala:33` — praise: one function decides every call, and an `Authorization` header is never rescued by a session. No route can forget either way in, and refusing the core's own client in `Config` closes the way round the CSRF value through `/auth/token`.
- `core/src/main/scala/forge/application/Acting.scala:9` — praise: one optional value instead of two fields makes a reference without an actor impossible to write down.
- `core/src/test/scala/forge/application/StoredEventsSuite.scala:12` — praise: literal JSON from before the change proves that old events, states and a running workflow still decode, which a round trip through the new code could not.
- `core/src/test/scala/forge/api/ChangeStreamSuite.scala:55` — praise: the test enters stages faster than the stream reads and asserts the exact interleaving with steps, which is the case the design was changed for.

## Out of scope

- note: if the core stops between `InstanceEntity.beginChange` and `ProposalEntity.confirm` (`ForgeApi.scala`, the confirm route), `Startup` starts the change from a proposal nobody has yet confirmed: `confirmedBy` is empty and, now, `acting` is absent. The empty name predates this change, but the record is now meant to hold someone to account. Suggested issue: carry the person and `acting` in `BeginChange`, or confirm the proposal again on start-up.
- note: `Oidc.loadKeys` fetches the keys inside a lock with a ten-second timeout and does not remember a failure. With the identity provider down and the cached keys over five minutes old, each call with any `Authorization` header, even a meaningless one, now queues behind that fetch. Suggested issue: remember a failed fetch for a few seconds.

- note (added by the implementer while looking at the page): a discarded proposal still shows its Confirm and Discard buttons. `app.js` sets `actions.hidden`, as it did before this branch, and the style sheet's `display` overrides it. The core refuses the act either way.

## Checks applied

- **General groups:** correctness, design and scope, error handling, concurrency and state, security, data (stored events and states), performance, tests, observability, API and compatibility, documentation, commit hygiene. Skipped: dependencies and build (nothing changed).
- **Languages:** `pr-review-scala`, all groups except build; `pr-review-typescript` for `app.js`, limited to promises, security and nullability, as it is plain browser JavaScript.
- **Project rules:** `docs/contributing/development.md` and `documentation.md`, `.githooks/commit-msg`, the pull request template, `ci.yml`. The repository has no `CLAUDE.md`, `REVIEW.md` or `.claude/rules`.
- **Languages in the documentation:** `mkdocs.yml` lists `scala` and `rust`, as a facet for pages that show code; no rule here requires every sample in both. The new documentation has no code sample, only an event stream and JSON, so no page, sample or limitations entry is missing for a language.
- **Spec against tests:** every scenario in `features/core/` has a test of its name.
- **Enforced by tooling, not reviewed:** commit headers (all 12 pass the hook), documentation rules, unused symbols (compiler warnings).
- **Run:** `docs check`: 28 pages, no problems. `speckit-bdd check`: 0 findings in 38 scenarios. `ConfigSuite` and `StoredEventsSuite`: 8 passed, on a copy of `HEAD` outside the repository.
- **Not run:** `ActorAccessSuite`, `ActingRecordSuite`, `ChangeStreamSuite`, `CredentialsSuite` and the rest of `sbt test`, because they start Postgres in Docker. They were read, not seen to pass.
