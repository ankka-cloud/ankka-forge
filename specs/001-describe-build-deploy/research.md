# Research: An Instance That Builds Itself

**Date**: 2026-10-01 | **Spec**: [spec.md](spec.md) | **Plan**: [plan.md](plan.md)

What the platform can and cannot do today, read from the ankka repository at `main` (14 commits
past v0.9.1) and its sibling repositories, and the decisions that follow. Nothing here was run
against a cluster; every claim about the platform is from its code and documentation. Where the
documentation and the code disagree, the code is what is recorded, and the disagreement is listed
under [Risks](#risks-to-settle-first).

Four findings change what the specification assumed. They are collected under
[Departures from the specification](#departures-from-the-specification) and the specification
has been amended to match.

---

## R1. The core is written in Scala

**Decision**: The core is a Scala ankka service with embedded hosting.

**Rationale**: Five things the core must do are available to a Scala service and to no other.

| The core must | Scala | TypeScript |
|---|---|---|
| Serve a page, set a cookie, redirect to sign in | `Html`, `Bytes`, `Respond(body, status, headers)` | Replies are 200 or 204 with no headers |
| Call the application as itself | `clients.services(name)`, presenting its certificate | "cannot call another service as themselves" |
| Call the control plane from inside the cluster | Its certificate files are mounted in its container | Only the sidecar holds certificates |
| Use more than one model and key, set timeouts and compaction | Any number of `AnthropicProvider`s, in code | One model, fixed sidecar defaults |
| Read the tokens a session spent | `forSessionMemory(id)` | No accessor |

Its logs are also readable through the control plane, which a process-hosted service's are not.

**Alternatives considered**: TypeScript, so that the core and the application share a language.
Rejected: each row above would need a new platform capability, which the specification rules
out.

## R2. The repository checks and builds; the core deploys

**Decision**: The repository's one workflow type-checks, tests, and builds and pushes an image
for every commit. The core deploys by calling the control plane's API itself: `PUT
/services/{project}/{name}` with a descriptor it composes. There is no deploy workflow and no
deploy credential in the repository.

**Rationale**: The specification had the repository's automation deploy. The platform's deploy
workflow cannot do what this feature needs, and what it would take to make it do so is worse on
every count than the core deploying.

- The generated `deploy.yml` has no inputs and a literal service name; the CLI refuses a
  descriptor whose name differs. One repository cannot be deployed as two services (the proving
  copy and the running application) without rewriting it.
- A GitHub-hosted runner cannot reach a local installation: every local name resolves to
  `127.0.0.1`. The platform's own notes record that the path from GitHub to an installation was
  only ever run against one public cluster. With the core deploying, nothing outside the cluster
  needs to reach in: the core calls GitHub and the control plane, and the cluster pulls the image
  from GHCR.
- The descriptor must carry the application's environment, including the reference to its model
  key, and differs between the two deployments. That belongs with the core, not in a repository
  the agent writes to.
- The core has to keep each version's descriptor anyway: the platform has no rollback, returns
  no descriptor, and records no image in a service's history. Putting a version back is applying
  its descriptor again.
- "Workflow succeeded" is not "rolled out". The workflow ends after one status read; the core
  has to poll for `Ready` itself whoever applies.

**Alternatives considered**: A protected deploy workflow taking the service name and descriptor
as inputs. Rejected: it needs a deploy token in the repository's secrets and a runner that can
reach the installation, and removes nothing from the list above.

## R3. The core carries the application's template

**Decision**: The template the application starts from is a directory in this repository,
`application-template/`, made from the output of `ankka init --language typescript` plus the
fixed parts in [contracts/application-template.md](contracts/application-template.md), with its
`package-lock.json` committed. It is packed into the core's image. The core creates an empty
private repository and writes the template as its first commit through the Git Data API.

**Rationale**: There is no TypeScript template repository. The template exists only inside the
`ankka` CLI, which the core does not have, and it has no lockfile although its own CI and
Dockerfile require one: it expects a person to run `npm install` and commit the result. An agent
with no shell cannot.

Because nothing can regenerate the lockfile, `package.json` and `package-lock.json` are
protected and **the agent cannot add packages**. The access check needs none: it verifies tokens
with `node:crypto`. This also removes the unvetted-dependency risk the specification had
accepted.

**Alternatives considered**: A GitHub template repository the operator publishes (one more thing
to set up, and its version could drift from the core's); running the CLI in a workflow to
generate the project (a workflow that rewrites the repository it runs in, and still no
lockfile).

## R4. Reaching the control plane and the identity provider from inside the cluster

**Decision**: The core calls both at their in-cluster addresses, trusting the service authority
whose root is mounted in its container, and presenting its own service certificate to the
control plane.

| Target | Address | How |
|---|---|---|
| Control plane | `https://ankka-controlplane.ankka-controlplane.svc:9000` | JDK `HttpClient` over `RotatingTls(serviceDir).contextRequiring("ankka://platform/controlplane")`; `Authorization: Bearer <deploy token>`; the published `ankka-controlplane-api` wire types |
| Identity provider, keys | `https://ankka-keycloak-service.ankka-auth.svc:8443/realms/ankka/protocol/openid-connect/certs` | Trusting `/var/run/secrets/ankka/service/ca.crt`; no client certificate |
| Identity provider, token endpoint | Same host | With `X-Forwarded-Proto`, `-Host` and `-Port` naming the public issuer, so tokens carry the issuer browsers see |

Both addresses and the public issuer are configuration, so an installation whose public names
resolve from inside can use those instead.

**Rationale**: On a local installation the public names resolve to the pod's own loopback. The
platform's `ServiceClients` cannot be used for the control plane, because it requires the callee
to identify as `ankka://<project>/<name>` and the control plane identifies as
`ankka://platform/controlplane`. `ankka-cloud`, the hosted product's service, already does
exactly what is decided here and is the model for the code. The control plane's network policy
admits pods of ankka workloads, its ACL takes a deploy token as a bearer, and a deploy token may
apply, expose and delete services and set a project's registry credential.

The configuration must be loaded with `ClusterConfig.load`, not `ConfigFactory.load()`, or the
certificate directory is not found.

**Alternatives considered**: Going out through the gateway and back with a Host override.
Nothing in the platform does this and the gateway's in-cluster service name is generated.

## R5. How a change runs and survives a restart

**Decision**: A change is a workflow (`ChangeWorkflow`) of short, repeatable steps, kept awake by
a durable timer. The code is written by an autonomous agent (`Builder`), which the platform
restarts on its own. The agent's `check` and `prove` tools do no outside work: they ask the
workflow for it and wait.

**Rationale**: Three platform behaviours decide this.

- **A workflow is not woken after a restart.** It resumes when something next sends it a
  message, and it is passivated after 120 seconds of silence; its pause and step timers are in
  memory. Timers are different: they are rows in Postgres swept once a second, and fire with
  nobody asking. So each change in progress has a `Heartbeat` timer that pokes its workflow
  every few seconds and re-arms itself until the workflow says it has ended. This is the pattern
  the platform's own notes describe ("a workflow mid-step survives a restart only because
  something polls it").
- **An autonomous agent is restarted by the platform** and carries on; a recorded model call is
  never repeated. That is what the writing needs. But **its tools run at least once**: after a
  crash the whole batch of tool calls from the last response runs again. So every tool must be
  safe to repeat.
- **A workflow step that had acted but not recorded runs again.** So every step must be safe to
  repeat too.

Putting every outside effect in a workflow step, each with a key that makes a repeat a no-op
(see [data-model.md](data-model.md), "What happens once"), satisfies both. The agent's tools
become requests keyed by what they ask for: `check` by the staged edits' content, `prove` by the
commit. Run twice, they ask twice for the same thing and receive the same answer.

Steps are kept short. A step that waits (for a check run, for a rollout) reads once and, if not
finished, pauses for a few seconds and repeats. A step never blocks for minutes: a step's thread
is not interrupted by its timeout, so a long step and its retry could overlap.

Component calls time out at `ankka.ask-timeout`, 10 seconds by default and applied even to
asynchronous calls. Tools that wait do so by polling a query, each poll well inside it.

**Alternatives considered**:

- *Everything inside the agent's tools.* Simple, but a tool re-run after a crash would repeat a
  deployment unless each tool rebuilt the workflow's bookkeeping.
- *One agent task per attempt, with the workflow feeding failures back as new tasks.* Each task
  has its own session, so the agent would lose its working context between attempts.
- *A request agent in a workflow step.* A request agent's turn is all-or-nothing and is not
  retried: a restart loses every tool round already paid for.

## R6. The access check, in a language that cannot express one

**Decision**: The access check is a protected module, `forge/access.ts`, that supplies the route
builders the agent must use. Each builder wraps the handler so that the check runs first. A
protected test fails the build if any route was built another way, and the core probes every
route on the proving copy.

**Rationale**: The clarified specification puts the check inside the application as a fixed
part. A TypeScript endpoint's ACL can only be one of four declared values. There is no form
that runs a function, and the one meant for signed-in users, `Acl.authenticated`, answers 503
unconditionally because the sidecar has no verifier. The platform checks nothing at the gateway.
So a per-person check can only be code that runs in the handler and reads the `Authorization`
header.

That makes "the agent cannot leave it out" something to enforce three times:

1. The agent's tools refuse to write `forge/**`.
2. `forge/test/guard.test.ts` builds the service's registry (`validate()` exposes every route
   with its handler and ACL) and fails unless every route's handler came from the protected
   builders and every endpoint's ACL is the protected one. It runs in CI; a commit that fails it
   has no image.
3. The core asks the proving copy for its routes (`/_forge/spec`) and calls each one as a caller
   with no token. Anything but `401` fails the version (FR-027a).

The declared ACL still does work: `allowCallers(internet, service(core))` means no other service
in the installation can reach the application at all, which matters because a project is not a
network boundary.

**Verifying a person's token without reaching the identity provider**: the application's
process holds no certificate and no authority file, and on a local installation cannot resolve
the provider's public name. So the core, which can reach it, puts the provider's public keys in
the application's environment (`FORGE_JWKS`), and re-applies the descriptor if they change. The
module verifies RS256 signatures with `node:crypto`, and checks issuer, audience, expiry and
role.

**Alternatives considered**: The core in front of every request (the option not chosen at
clarification). A platform verifier in the sidecar (a new platform capability).

## R7. How the core calls the application

**Decision**: Through the platform's service client, which presents the core's certificate. The
application sees `caller = { kind: "service", project, name }`, established from the connection
and not from a header.

| The core wants to | It sends | The access check allows |
|---|---|---|
| Read for a question or a sweep (running) | Nothing extra | Routes that read only |
| Run a check as a stand-in user (proving) | `x-forge-stand-in: alice` | Every route, as that user |
| Probe as someone with no token | `x-forge-probe: 1` | Nothing: `401` |

The stand-in header is honoured only in `proving` mode, so a stand-in user can never act on the
running application (FR-012). The proving copy is not exposed, so nothing outside the cluster
reaches it, and its ACL admits only the core, so nothing else inside does either.

"Reads only" is decided by the route: a `GET` or SSE route not marked `changes`. HTTP routes
carry no query-or-command marking in the platform, so the mark is the module's own, and the core
checks it against the purpose: an operation the purpose says changes must be on a route that
says so, or the version fails.

**What stays unenforced**: nothing stops a `GET` handler the agent wrote from calling a command.
The instructions forbid it and the purpose would show it; no test can prove it. See Risks.

## R8. Signing in, and the two roles

**Decision**: People sign in through the installation's identity provider with the
authorization-code flow, to a client the operator creates for the forge. The two roles are realm
roles the operator creates and grants there.

- **Client** `ankka-forge`: confidential, code flow with PKCE, redirect to the core's address.
  Its tokens must carry `sub`, the realm roles and the audience `ankka-forge`. The realm has
  none of the usual built-in scopes, so the operator adds a client scope with those three
  mappers. [quickstart.md](quickstart.md) has the steps.
- **Roles** `forge-builder` and `forge-application-user`, as realm roles. They appear in the
  token as `realm_access.roles`.
- **The core's session**: a key value entity keyed by a random cookie id, holding the person's
  tokens. Each request reads it in the handler and refreshes the access token when it is near
  expiry. Access tokens live five minutes, so a withdrawn role stops being honoured within five
  minutes, well inside FR-007.
- **Where the core checks**: in the handler, through one base class, not in `Acl.Authenticate`.
  The ACL runs on the server's dispatcher and may do no I/O, and reading a session is I/O. This
  is the rule `ankka-cloud` follows.
- **An application user's token**: the application is an HTTP API, so its users need a bearer
  token. Anyone signed in to the core's page can copy their current access token from it. A
  person with only the application-user role sees that and the application's address, and
  nothing else.

**Rationale**: The platform "authenticates its operators, not your service's users": it gives a
service no realm, client or token check. The identity provider is there, though, and one sign-in
for both roles is what the specification asks for. A Scala service that did browser sign-in
against this provider exists in `ankka-cloud`'s history and is the model for the code.

**Alternatives considered**: Reusing the platform's `ankka-controlplane` scope for the roles. It
works with no realm changes, but every token would then also be valid at the control plane as
that person.

## R9. Writing to the repository

**Decision**: The core writes through GitHub's Git Data API with one token. The agent stages
edits in the core; `check` turns the staged edits into one commit.

- A commit is made from a tree built on the branch's head, and the branch is moved with a
  compare-and-set on its ref. One `check` is one commit is one CI run. Committing each file
  separately would start a run per file.
- The commit message is the agent's, with the trailer `Forge-Edit: <changeId>.<n>`. Before
  creating a commit the step reads the branch: if its head already carries that trailer, the
  commit exists and is reused.
- The CI run for a commit is found by the commit's SHA. On failure the core fetches the failed
  job's log, keeps the type-checker's errors (`path(line,col): error TSnnnn: …`) and the test
  runner's failure block, and gives the agent that, cut to a limit.
- CI uses no secrets, so its logs contain none; they are scrubbed for token-shaped strings
  anyway before the agent or a builder sees them.

**The token**: a personal access token with `repo` and `workflow` (the first commit writes a
workflow file). A second token with `read:packages` only is what the cluster uses to pull
images; it is stored in the cluster by the control plane and the first must not be.

**Alternatives considered**: The Contents API (one commit per file); a GitHub App (the right
answer beyond a proof of concept; more to set up for one).

## R10. Deploying, proving, replacing and putting back

**Decision**:

- **Names**: the running application is `<application>`; the proving copy is
  `<application>-proving-<epoch>`. Both are in the core's project, each with its own database.
- **Descriptor**: composed by the core for each deployment: the image for the commit, hosting
  `process`, the template's protocol version, and the environment in
  [contracts/application-template.md](contracts/application-template.md). The model key is a
  `secretKeyRef` to a Secret the operator made, so the core never holds it (FR-058a).
- **Rolled out** means `lifecycle == "Ready"` and `confirmed == true` at the generation the
  apply returned. The platform reports `Failed` after ten minutes; the core's own bound is
  shorter and configurable.
- **Applied once**: before applying, the step reads the service. If its image is already the one
  wanted, the apply has happened and is not repeated (every apply, even an unchanged one, adds a
  generation and a history entry).
- **Putting back** is applying the previous version's stored descriptor.
- **Exposing** the running application is done once, after its first rollout. Exposure survives
  later applies.
- **Private images**: at start-up the core sets the project's registry credential
  (`PUT /projects/{id}/registry`) from the pull token. One credential serves every service in
  the project.
- **Emptying the proving copy**: the platform never deletes a service's database, and a
  re-created service of the same name gets its old data back. So the operator empties the
  proving copy by raising `FORGE_PROVING_EPOCH`: the next change proves on a new name, hence a
  new database, and says it was proven on fresh data.

**Rationale**: `Ready` means "the platform can route to it", not that the application works,
which is why the probe, the checks and the sweep exist. Tags must be unique per build because
the pull policy is `IfNotPresent`: the commit SHA is.

## R11. What the agent is given to write ankka

**Decision**: The core's image carries the platform's published guidance for its platform
version, taken from the marketplace repository at the tag `ankka-v<version>`. The rules of the
seven skills relevant to TypeScript (about 74 KB) are in the `Builder`'s instructions from the
first call; the reference pages behind them (about 300 KB across 23 pages) are read on demand
with `read_guidance`. The instructions add what the skills omit or get wrong for this setting.

**Rationale**: The public docs site serves only the latest release; the marketplace tag is the
only versioned bundle. The whole set is 1.9 MB with every page duplicated across skills and
every page carrying Scala and Python samples, too much to put in every call. The additions the
instructions must make, each from a finding:

- Import the route builders from `forge/access.ts`; never declare an ACL.
- `Acl.authenticated` and `req.principal` do not work; use `who()`.
- A view answers `get` and `all` (at most 1,000 rows) and nothing else; filter in the handler.
- A stored field added later must be `s.option`; never rename a field, a case or a manifest.
- A top-level string reply is text, not JSON; errors are text.
- No packages can be added. No shell exists; `check` is the only feedback.
- Topic names come from `topic()`.
- The docs' examples pin old versions (`ankka@0.6.0`, protocol `1.0`); the template's are right.

## R12. Topics

**Decision**: Topics are supported behind a configured broker, and are the last capability to
be built and verified. Topic names in the application come from `topic(name)`, which prefixes
them on the proving copy. The core holds a Kafka client of its own to publish to and read the
proving copy's topics during checks.

**Rationale**: Topic names are fixed strings in the application's classes; with one image
deployed twice, the proving copy would read and publish on the running application's topics
unless the name is computed from the environment at start-up (FR-029a). Messages are plain JSON
in CloudEvents binary mode, so the core can produce and read them without the SDK.

This is the least-proven path in the platform for TypeScript, which is why it is last:

- There is no broker in the TypeScript test kit and no in-memory one, so the repository's checks
  can test a topic component only at unit level.
- The documentation says `ANKKA_KAFKA_BOOTSTRAP_SERVERS` in a descriptor reaches the sidecar,
  which is what reads it. The operator's code sends only `ANTHROPIC_*`, `ANKKA_MODEL_*` and
  `ANKKA_DB_*` there. If the code is right, a deployed TypeScript service with a topic component
  will not start. See Risks.

Without a configured broker the core tells the `Conversation` agent so, and a request that needs
topics is left out of the proposal with that reason.

## R13. Agents inside the application

**Decision**: Allowed. The application's model key reaches its sidecar by `secretKeyRef`. The
repository's checks run agents against a scripted model (`ANKKA_MODEL_SCRIPT`); the proving copy
is the first place they meet a real one, and where judged checks run.

**Rationale and limits**:

- The platform routes `ANTHROPIC_*` to the sidecar: the application's process, and so the code
  the agent wrote, never sees the key.
- A sidecar has one model and one key, and fixed timeouts: two minutes per model call, ten
  seconds for a non-streaming HTTP route. An operation that waits for an agent's answer on an
  ordinary route will time out; the instructions tell the `Builder` to use a streaming route or
  a workflow.
- A deployed TypeScript service's token usage cannot be read: there is no metric and no client
  call. The instance neither shows nor limits the application's usage; the operator limits it
  on the key.
- Autonomous agents are declarable in TypeScript but have no unit test kit and no TypeScript
  examples in the guidance. They are not forbidden, and the instructions prefer request agents
  with workflows.

## R14. Answering questions

**Decision**: One request agent, `Conversation`, per builder conversation, with read-only tools
and `propose_change`. A builder's message is one turn, run by a small workflow with a deadline;
the page polls for the answer.

- **What it can read**: the purpose and changes (the core's own entities); the running
  version's source (GitHub, at `main`); the platform's status and history for both deployments
  (control plane); the application's reading operations (service client).
- **What it cannot**: the application's output. The control plane's log route refuses a
  process-hosted service, which is what the application is. Nor can it see traces, agent
  sessions or entity state of a deployed service. Only what the application's own routes return.
- **The basis of an answer** is recorded by the tools as they are called, so it does not depend
  on the model reporting it.
- **A turn that is lost**: a request agent's turn is not journalled; a restart mid-turn loses
  it. Each turn has a timer set at its deadline that marks it "not answered" if it has not
  ended, which is FR-057's other outcome.
- **Finding records**: a view lists at most 1,000 rows with no filter, so "find" for a kind of
  record means the first 1,000. An answer that rests on a listing says so, and says when the
  listing was full.

## R15. The page

**Decision**: The core serves one page and its script and stylesheet as routes (`Html`,
`Bytes`), from files in its image, written without a build step. The page polls JSON routes
every two seconds while a change or a turn is in progress.

**Rationale**: Views, entities and workflows do not stream; only an endpoint's own source can be
sent as events, with no event ids or resumption and with the server's default 60-second idle
timeout. Polling an entity's query is strongly consistent, survives a reload, and is what the
platform's own console does. Two seconds is comfortably inside the ten the specification
requires. A route answers within the HTTP request timeout, so each poll is a read, never a wait.

## R16. Limits and usage

**Decision**: The platform counts tokens and caps nothing, so the core enforces every limit
itself, at the points where it can stop work without leaving something half-done.

| Limit | Counted from | Enforced |
|---|---|---|
| Attempts per change | `check` and `prove` requests | The tool refuses the next one |
| Usage per change | The `Builder` task's running total, plus the judge's sessions | Every heartbeat; a tool refuses when over; the task is cancelled, which takes effect at the end of the model call in progress |
| Time per change | The change's start | The same |
| Iterations | The platform's own per-task budget | The platform fails the task |
| Usage and time per turn | The session's total before and after; the turn's deadline | Tool round-trip limit on the agent; the deadline timer |

"Exceeds by no more than the step in progress" (SC-013) holds because a cancelled task stops at
the end of its current model call and the workflow starts no further step.

The `Builder`'s session is replayed to the model on every call. Compaction is turned on for it
(a Scala service can configure it), or usage grows with the square of the number of calls.

## R17. Stored data across versions

**Decision**: Three defences, in the order they act.

1. **Instruction**: the platform's rule for evolving stored data, given to the `Builder` as its
   own section: add, never alter; a new field is optional; a field, case or manifest name is
   never changed.
2. **The proving copy** (FR-028): data earlier versions wrote there is read back by the new one.
3. **The sweep** (FR-030a): a sample of real records is read before and after the replacement.

**Rationale**: A stored event the new code cannot decode makes that entity unrecoverable, and no
test kit feeds old stored bytes to new code, so the repository's checks cannot catch this at
all. The failure shows as a `500` on reading the record, which is exactly what 2 and 3 look for.
A view does not rebuild when its code changes, so a changed view answers old rows in their old
shape: that is a different answer, not an error, and is caught only by 2 where a check reads it.

## R18. How the core is tested

**Decision**:

- **Domain rules** (proposal validation, difference between purposes, check expectations, the
  trailing-reads rule): plain unit tests.
- **Entities**: the platform's entity test kits.
- **The change workflow, the agents and the endpoints**: the integration kit (`AnkkaTestKit`),
  with the model scripted by `TestModelProvider` and GitHub, the control plane, the identity
  provider and the application each replaced by a small HTTP server in the test. `restartService()`
  is how User Story 5 is tested at every stage.
- **The application template**: its own `npm test` in this repository's CI, covering the access
  check's decision table and the guard test, including that the guard fails on an unwrapped
  route.
- **The whole thing**: the reference journey on a local installation, by hand, as
  [quickstart.md](quickstart.md) describes. It needs real GitHub and a real model and is not in
  CI.

## R19. Models

**Decision**: Model names are configuration, one each for `Builder`, `Conversation` and `Judge`,
defaulting to `claude-opus-5-5`. The core's key is one Secret; the application's is another.

---

## Risks to settle first

Each is something the code says should work and nobody has run, or a disagreement between the
platform's documentation and its code. They are ordered by how much of the plan depends on them,
and the first tasks should be the experiments that settle them.

| # | Risk | If it fails |
|---|---|---|
| 1 | A descriptor-deployed service calling the control plane with its own certificate and a deploy token. The policy, certificate and ACL rules admit it; both existing callers are deployed by manifest. | The core cannot deploy from inside. Fallback: the public address, which rules out a local installation. |
| 2 | A private repository's image on GHCR pulled by the cluster with a `read:packages` token. The platform's own task for this is open. | Make the package public, or host images elsewhere. |
| 3 | The application's process at its fixed 100m CPU and 128 Mi. Not settable in a descriptor. | The application is slow or is killed under load. No remedy without a platform change. |
| 4 | `ANKKA_KAFKA_BOOTSTRAP_SERVERS` reaching the sidecar of a deployed TypeScript service. Documentation and operator code disagree. | Topics do not work for the application until the platform is fixed. Requests 1 to 6 of the journey are unaffected. |
| 5 | Check-run time. Each attempt installs, type-checks, starts a sidecar and Postgres in Docker, and builds and pushes an image. | Fewer attempts fit in 45 minutes (SC-002). |
| 6 | The agent writing ankka at all (the specification's first question). | This is what the proof of concept measures. |
| 7 | A `GET` route that calls a command. Not detectable by any test. | A question could change data. The instructions, the purpose's marking and a human reading the source are the only defences. |
| 8 | Workflow wake-up by timer is derived from the platform's notes and code, not from a documented guarantee. **Settled 2026-10-01 (T007, `core/src/test/scala/forge/platform/PlatformBehaviourSuite.scala`)**: after `restartService()` a paused workflow with no heartbeat did not move; one poked by a durable timer finished. Two further findings: a fired timer is deleted by name after its handler succeeds, so a heartbeat re-arms under a new name each time (`…-<n>`); and a request agent's entity is passivated while its own tool or model call runs (only shard messages count as activity), so the core raises the idle timeout to 30 minutes. A component call from a step longer than 10 seconds succeeds with `ankka.ask-timeout` raised. | The heartbeat needs a different trigger. |

## Found in implementation

What building the core and its tests found about the platform, beyond the risks above. Each is
handled in the code; each is a reason the code looks the way it does.

1. **An entity is passivated while its own work runs.** Idle passivation counts only messages
   delivered through the shard, so a request agent waiting on a model call or a tool is "idle" and
   is stopped part-way: after 120 seconds by default, after 10 in the test kit. The core raises the
   idle timeout to 30 minutes (`core/src/main/resources/application.conf`). Found by the T007 spike.
2. **`ankka.ask-timeout` caps every component call at 10 seconds**, including a workflow step's call
   to an agent. Raised in `application.conf`, and proven by the spike; now 15 minutes, since a turn
   may run for 10.
3. **A fired timer is deleted by name once its handler succeeds**, so a timer that re-arms itself
   under the same name is undone. The heartbeat re-arms as `hb-<kind>-<id>-<n>`.
4. **A workflow step must not ask the autonomous agent for its state.** The agent may be inside a
   tool waiting on that same workflow; the step then waits for the agent and the agent for the
   step. The Builder's usage is read from its task's session record (`task:<id>`), which never
   waits. Found by the restart suite.
5. **A tool that runs again after a restart must ask for the same thing.** The Builder's `check`
   is keyed by what is staged; when it runs again after the first run committed the staged files,
   it re-attaches to the last check with its message. Found by the restart suite.
6. **ankka's codecs omit a field equal to its default.** A pending turn's JSON had no `status`. The
   core's HTTP answers use their own codec configuration that writes every field (`api/Wire.scala`).
7. **The Git Data API cannot write to an empty repository.** The repository is created with one
   initial commit (`auto_init`), and the template is written on top of it.
8. **A job's log is served from a redirect to a signed URL.** The core follows it without the token,
   so the token never goes to another host.
9. **The platform's sidecar image is published for amd64 only.** On an arm64 machine the
   integration test runs it emulated, about 40 seconds; on GitHub's runners it is native.

## Found on an installation

The first instance deployed to an installation, 2026-10-01.

1. **Risk 1 is settled.** From inside the cluster the core set the project's registry credential
   through the control plane (its own certificate and a deploy token), read the identity
   provider's keys at its in-cluster address, and reached GitHub.
2. **ankka 0.9.1's `AnthropicProvider` gives every real tool call empty arguments.** It reads a
   tool call's input with `JsonValue.toString`, which renders `{request=…, purpose={…}}`, not JSON;
   the parse fails and the arguments become `{}`. Tests with the scripted model never take that
   path. The core carries a copy with the fix (`agents/AnthropicModel.scala`) until ankka releases
   one. The TypeScript sidecar uses the same provider, so the application's agents have the same
   fault until the platform is fixed.
3. **A proposal is slow with Opus and thinking.** A purpose written as one tool call took longer
   than the 3-minute turn limit. Turns now have 10 minutes; that instance's Conversation uses Sonnet.
4. **A service whose Secret does not exist yet reports `Failed`** once the 10-minute rollout deadline
   passes, and recovers on its own when the Secret appears. A project's namespace exists only after
   its first service is applied, so Secrets cannot be made before that.
5. **Setting a project's registry credential rolls every service in the project.**
6. **A credential saved with a trailing newline breaks HTTP headers.** The core trims what it reads;
   the platform's sidecar may not.
7. **The core's first change succeeded** (2026-10-01): reference request 1, 14 minutes from
   confirmation, four provings. The probe was widened to accept `400`, the platform refusing a body
   that does not decode before any handler runs. The page failed to draw a proposal whose JSON left
   out empty lists; every domain codec now writes every field.
8. **The application's images are pulled through the installation's registry cache**: pods name the
   cache's address for a `ghcr.io/…` image.

## Departures from the specification

Found in planning, written into the specification's Clarifications as planning findings, and
confirmed by the owner on 2026-10-01.

1. **The core deploys; the repository checks and builds** (R2). The specification said the
   repository's automation deploys. FR-018 is now satisfied by there being no deploy credential
   in the repository at all, and the "runner or tunnel" dependency is gone.
2. **The template is the forge's own, derived from the platform's** (R3). There is no template
   repository to start from.
3. **The agent cannot add packages** (R3). The specification had assumed it could and accepted
   the risk.
4. **The application's model usage is not shown** (R13). The platform has no way to read it.

Two limits on what a question can find, which the specification's assumptions now state: a
listing returns at most 1,000 records, and a withdrawn role is honoured for up to five minutes.
