# Review: A builder under a leave (`main...HEAD`, 004-builder-under-a-leave)

**Verdict:** Approve with comments. Nothing blocks; the "Should fix" items are expected before merge or answered with a reason.

**What it does:** Admits a third kind of caller on `/api`: a service the operator lists, carrying a leave token the platform has verified, for a person Keycloak says may sign in and holds the builder role. It may only read. The core, the application template and the Builder's guidance move to ankka 0.23.0 with it.

**Should it exist:** yes, because the alternative (003's actor) makes a service hold a person's full sign-in. It sits where it should: one member in the API's access rule and one branch in `Callers`, with the read-only rule left to the runtime.

**Read:** in full: every Scala file in the diff, main and test; `spec.md`, `plan.md`, `tasks.md`, `research.md`, `data-model.md`, `quickstart.md`, both contracts; the diffs of `docs/`, `deploy/`, `features/`, `GLOSSARY.md`, `tools/` and `application-template/`. Skimmed: `Cargo.lock` (its changed lines), the fetched guidance, `plugin/skills/**` (rendered; `docs check` holds it to its source). Not read: `tools/docs/uv.lock`, `checklists/requirements.md`. Opened outside the diff: `ForgeApi`, `ChangeStream`, `Sessions`, `Startup`, the template's `forge/src/access.rs`; and in ankka `v0.23.0`, `Admission.scala`, `ActingRules.scala`, `LeaveTokens.scala`, `RequestContext.scala` and the leave part of `auth-oidc`. Needs another reviewer: this changes authentication, so a security reviewer should see `Callers`, `CoreAccess.api` and `BuilderDirectory`.

**Size:** 73 files, +2331 -101 hand-written lines, most of them specification, documentation and tests; about 260 are core source. If it is split, commit 99fc8a1 (the move to ankka 0.23.0) stands alone, and is the only part that affects existing instances' applications.

## Blocking

None.

## Should fix

- `docs/reference/limitations.md:64` — issue (non-blocking): the row says a withdrawn role is honoured, under a leave, for "one minute for a new call and five for an open stream". A stream can be opened on a remembered answer up to a minute after the withdrawal, and then last its leave token's five minutes, so the bound from the withdrawal is about six, as SC-003 and the spec's edge cases say. `docs/contributing/documentation.md` asks that facts on these pages be the code's. Suggestion: "one minute for a new call and about six for a stream", then `docs sync` for the two rendered copies.
  Resolved: "about six" there and in roles-and-access.md, b102cb9
- `core/src/main/scala/forge/access/BuilderDirectory.scala:109` — issue (non-blocking, if-minor): every `404` is read as "not a builder", including one that means the admin API is not at the address asked. `Oidc.scala:180` builds that address as `<backchannel>/admin<realm path>`, so an issuer with a path prefix (`https://id.example/auth/realms/ankka`) gives `/admin/auth/realms/ankka` where Keycloak serves `/auth/admin/realms/ankka`; sign-in works with such an issuer. Every builder would be told they lack the role, and the start-up check would pass, because `answers()` also accepts a `404`, so the operator hears nothing (the case FR-011 is for). It fails closed, and the documented issuer has no prefix. From reading, not run. Suggestion: put `/admin` before the last `/realms/`, and have the start-up check ask something that must answer `200`, or tell Keycloak's own "user not found" body from any other `404`.
  Resolved: `/admin` goes before the realm, and the start-up check asks `/users/count`, which must answer 200; two tests, and the code run against Keycloak 26.7.4 at the root and under `/auth`, 0ca3d9b
- `core/src/test/scala/forge/api/LeaveAccessSuite.scala:45` — issue (non-blocking): only `refused` adds a token to `sent`, so the suite's check that no log line holds a leave token (FR-019, T006 "over the whole suite") never looks for the token of an admitted call. Code that logged the token on admission would pass. Suggestion: record the token in `ForgeFixture.underLeave`, or in `ActingService.send`, so every token used is checked.
  Resolved: every leave token a test calls with is looked for, 0122ee9
- `core/src/test/scala/forge/api/ChangeStreamSuite.scala:261` — issue (non-blocking): the test never asserts that the first stream opened. A refused first call also ends its body, so `until(f.ended)` holds and the final `403` still passes. As written it could pass without a role ever having been withdrawn from someone who was following. Suggestion: `assertEquals(f.status, 200)` before the role is withdrawn.
  Resolved: the first stream's 200 is asserted before the role is withdrawn, 0122ee9
- `GLOSSARY.md:3` — issue (non-blocking): "A term marked has still to be settled by `/speckit-clarify`" lost its marker; it read "A term marked *Proposed.* has still to be settled …; none is, at present". Suggestion: restore the original sentence, which is still true.
  Resolved: the sentence is restored, b102cb9

## Nits

- `core/src/main/scala/forge/api/ForgeApi.scala:57` — nitpick (non-blocking): the edited comment was not wrapped again and runs to about 170 characters. The same happened in `docs/deploy/identity-provider.md` ("How the core reaches it") and `docs/reference/core-api.md` (the stream's end).
  Resolved: all three wrapped, 0ca3d9b and b102cb9
- `docs/reference/core-api.md:3` — nitpick (non-blocking): the page's `description` still says "the JSON routes the page and an actor call"; the page now has three kinds of client, and this line is what the index and the skills show.
  Resolved: the description no longer lists the clients, b102cb9
- `docs/deploy/troubleshooting.md:32` — nitpick (non-blocking): one refusal under a leave has a row; `503 the identity provider could not be asked` and `does not admit the acting service` are as likely to reach an operator.
  Resolved: both rows added, b102cb9
- `core/src/test/scala/forge/fakes/TestIdentity.scala:119` — nitpick (non-blocking): the `else` branch is indented by one space, unlike the rest of the file.
  Resolved: indented as the rest, 0ca3d9b

## Questions

- `core/src/main/scala/forge/api/AuthEndpoint.scala:30` — question: a service of the installation that calls `/api` with no leave was answered `403` by the old rule and is now answered `401 authentication required`, since the new member offers a challenge. It is still refused, so SC-005 holds, but `contracts/core-api.md` lists that `401` only for a bad leave token. Is the change of status meant? A line in the contract would settle it.
  Answered: it follows from the rule and is kept; the person agreed to state it, and the contract and the API page now do, b102cb9
- `Description` — question: `research.md` says the pull request will state, under its risks, that an existing instance's changes fail until the new protected files are committed to its application's repository by hand. There is no pull request yet to check. Will its "Risk and rollback" section carry that, and that quickstart's "By hand" part has not been run?
  Answered: yes, both are in the pull request, under "Risk and rollback" and "How it is tested"

## Praise

- `core/src/main/scala/forge/api/AuthEndpoint.scala:26` — praise: admitting the service through `Acl.Authenticate` makes the runtime apply its own leave rules to every route, whatever the order of the members, so a route added later is held to read-only without anyone remembering. `Callers` refuses a changing call again.
- `core/src/main/scala/forge/access/BuilderDirectory.scala:71` — praise: calls about one person share the open question, an answer is dated from when it was asked, and an outage is never remembered or covered by an older answer. Each of these has a test.
- `specs/004-builder-under-a-leave/research.md` — praise: it says plainly what was not verified, and corrects its own earlier record of an analysis that had not been run.

## Out of scope

- note: the fetched guidance pages `reference/rust-sdk.md` and `get-started/first-service-rust.md` name the crate `0.22.0` while the template uses `0.23.0`. ankka's own docs at `v0.23.0` say so (at `v0.22.0` they said `0.21.0`), so the fetch is faithful. File it with ankka: its release does not raise the version in those pages.

## Checks applied

- **General groups applied:** correctness, design and scope, error handling, concurrency, security, performance, tests, observability, API and compatibility, dependencies, documentation, commit hygiene. **Skipped:** data and migrations (nothing is stored).
- **Language skills:** `pr-review-scala`, all groups except actors and persistence (no actor or stored type changes). `pr-review-rust` and `pr-review-python` were not loaded: the Rust change is one field in a test and version numbers, the Python change one version pin.
- **Project rules read:** `docs/contributing/` (documentation, platform-upgrade, development), the pull request template, `.githooks/commit-msg`, `ci.yml`. There is no `REVIEW.md`, `CLAUDE.md` or rule file.
- **Samples in every language:** no rule in this repository asks for it. `docs/contributing/documentation.md` has only an optional `languages` key (`scala`, `rust`) for pages that show code, and this diff adds no code sample to `docs/`. No finding.
- **Spec against diff:** the requirements and the tasks marked done were compared with the code; the gaps found are the first three items above. The application is not opened by a leave: its access check admits people only through the gateway and asks for a role, and a leave carries none.
- **Tooling:** the compiler runs with `-Wunused:all`; no formatter is configured for the core.
- **Run:** after `reload`, on ankka 0.23.0: `sbt test` in `core/`, 191 passed, 0 failed; `docs check`, 28 pages, no problems; `speckit-bdd check`, 0 findings; `.githooks/check-commits main HEAD`, passed. **Not run:** the template's cargo tests and the Builder's examples (they need Docker; CI runs them), and anything against a real Keycloak or an installation.
