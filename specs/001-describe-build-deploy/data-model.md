# Data Model: the core

**Date**: 2026-10-01 | **Spec**: [spec.md](spec.md) | **Research**: [research.md](research.md)

What the core stores, how each thing changes, and how every effect outside the core is made to
happen once. The application's own data is whatever the agent writes and is not modelled here.
The shapes of a purpose, a proposal and a check are in
[contracts/purpose-and-checks.md](contracts/purpose-and-checks.md).

## Components

| Component | Kind | Id | Holds |
|---|---|---|---|
| `InstanceEntity` | Event sourced entity | `instance` (one) | The purpose, the running version, the application's state, the change in progress |
| `ProposalEntity` | Event sourced entity | proposal id | One proposal and what became of it |
| `ChangeEntity` | Event sourced entity | change id | One change: stage, steps, limits, outcome |
| `ChangeWorkflow` | Workflow | change id | Where the change is, and what it has asked the outside world for |
| `WorkspaceEntity` | Event sourced entity | change id | The agent's staged edits |
| `ConversationEntity` | Event sourced entity | conversation id | Who owns it and its turns, in order |
| `TurnEntity` | Event sourced entity | turn id | One message from a builder and its answer |
| `TurnWorkflow` | Workflow | turn id | Runs the `Conversation` agent for a turn, to a deadline, kept awake by a `Heartbeat` |
| `SessionEntity` | Key value entity | cookie id | A signed-in person's tokens |
| `Heartbeat` | Timed action | | Pokes a workflow, re-arms until it has ended |
| `Deadline` | Timed action | | Ends a turn as not answered; ends a change that is past its time |
| `KeysRefresh` | Timed action | | Re-reads the identity provider's keys; re-applies if they changed |
| `OwnerIndexEntity` | Key value entity | builder's subject | A builder's conversations, newest first |
| `KeysRefresh` | Timed action | | Re-reads the identity provider's keys; re-applies the running application with new ones |
| `Conversation` | Request agent | conversation id | See [contracts/agent-tools.md](contracts/agent-tools.md) |
| `Builder` | Autonomous agent | change id | The same |
| `Judge` | Request agent | one session per judgement | The same |

Every id the core mints is a short random string with a prefix (`c-`, `p-`, `t-`, `v-`), except
the instance's.

## InstanceEntity

| Field | Type | Notes |
|---|---|---|
| `purpose` | Purpose, optional | Absent until the first change is done |
| `application` | `none` \| `changing` \| `running` \| `failed` | FR-048. `failed` only when no version has ever run and the last change failed |
| `running` | Version, optional | The version that is the running application (FR-034) |
| `previous` | Version, optional | The one before it, kept for putting back |
| `changeInProgress` | change id, optional | At most one (FR-052) |
| `repository` | owner, name, URL; optional | Set when the repository is created |
| `address` | URL, optional | The running application's address, once exposed |
| `lastProvenRun` | run token, optional | The `${run}` of the checks that passed for `running` (FR-028) |
| `provingEpoch` | integer | From configuration; which proving copy is in use |
| `keysApply` | `{ keysId, generationBefore }` per deployment; optional | Recorded before a re-apply that changes only the identity provider's keys, so that a repeat can tell it has happened |

**Version**: `{ id, commit, image, descriptor, provenAt, runningFrom, runningUntil }`.
`descriptor` is the whole descriptor that was applied for the running application. It contains
names and references and no secret (FR-058).

**Commands and what they guard**

| Command | Refused when |
|---|---|
| `beginChange(proposalId, basedOnRevision, by)` | A change is in progress; `basedOnRevision` is not the current revision |
| `recordRepository(…)` | One is already recorded with a different name |
| `completeChange(changeId, purpose, version, run)` | `changeId` is not the change in progress |
| `abandonChange(changeId, running)` | The same. Leaves the purpose as it was |

`beginChange` is the single point that makes "one change at a time" and "a stale proposal cannot
be confirmed" true: it is one entity, and an entity handles one command at a time.

## ProposalEntity

`{ id, request, requestedBy, conversationId, basedOnRevision, purpose, difference, status, at }`

```text
open ──confirm──▶ confirmed
  │
  ├──discard────▶ discarded
  └──(purpose moved on)──▶ stale        decided when someone tries to confirm it
```

A proposal is immutable once stored. "Change the proposal" is a new proposal; the old one is
discarded (User Story 1, scenario 3).

## ChangeEntity

| Field | Notes |
|---|---|
| `id`, `proposalId`, `request`, `confirmedBy`, `confirmedAt` | FR-008, FR-049 |
| `stage` | See the diagram |
| `steps[]` | Appended, never edited. See Step |
| `limits` | `{ attempts, tokens, minutes }` as configured when the change began (FR-050) |
| `attempts`, `usage`, `startedAt`, `endedAt` | FR-047 |
| `cancel` | `{ by, at }`, optional (FR-051) |
| `outcome` | `done` \| `failed` \| `cancelled`, with `reason`, `stageReached`, `lastTried` (FR-046) |
| `commits[]`, `branch` | The edits, in order |

**Stages**

```text
            ┌──────────────── check failed / prove failed ───────────────┐
            ▼                                                            │
preparing ─▶ writing ─▶ checking ─▶ proving ─▶ replacing ─▶ finishing ─▶ done
   │           │           │           │           │
   │           │           │           │           └─ not ready, or sweep failed ─▶ putting-back ─▶ failed
   └───────────┴───────────┴───────────┴─ limit reached, or a dependency gave up ─────────────────▶ failed
   └───────────┴───────────┴───────────┴─ cancelled ───────────────────────────────────────────────▶ cancelled
```

| Stage | What is happening | Leaves when |
|---|---|---|
| `preparing` | The repository exists (created on the first change); the branch exists; `PURPOSE.md` is committed; the `Builder`'s task is created | All four are true |
| `writing` | The agent is reading and staging edits | It calls `check` or `prove`, or ends its task |
| `checking` | A commit is made and its check run awaited | The run concludes |
| `proving` | The commit is deployed to the proving copy, probed, read back and checked | Everything passed, or something failed |
| `replacing` | Sweep before; apply to the running application; wait for ready; expose if first; sweep after | The sweep after passed, or something failed |
| `putting-back` | The previous version's descriptor is applied and awaited | Ready |
| `finishing` | `main` is moved to the commit; the instance records the purpose and version | Recorded |

`checking` and `proving` return to `writing` on failure, with the failure as the tool's result.
`replacing` does not: once the running application has been touched, a failure ends the change.
Cancellation after `replacing` has begun is honoured at its end, by putting back.

**Step** (FR-043): `{ n, at, kind, summary, link, detail }`

| `kind` | `detail` |
|---|---|
| `edit` | commit, message, files |
| `check-run` | run id, conclusion, the failure excerpt given to the agent |
| `deployment` | target (`proving` \| `running`), image, generation, lifecycle, the platform's `detail` verbatim |
| `probe` | routes probed, any that answered |
| `read-back` | check id, step, expected, received |
| `acceptance-check` | check id, each step's request, answer, expectation, tries, judge's reason |
| `sweep` | `before` \| `after`, per kind of record: how many read, how many answered. Never the answers (FR-030a) |
| `put-back` | version put back |
| `note` | a wait, a retry, a limit, a cancellation |

## ChangeWorkflow

State: the stage, and one **request** at a time from the agent's tools.

| Request | Key | Result kept |
|---|---|---|
| `check` | The hash of the staged edits and the message | commit, run id, conclusion, excerpt |
| `prove` | The commit | passed, or the failures |

A tool asks with its key. If the workflow already has a result for that key, it answers at once.
If it is working on that key, the tool waits. So a tool that runs twice asks for one thing.

Every step is short: it reads the outside world once, and either moves on or pauses a few
seconds and runs again. Steps that wait have a bound (FR-053): a check run that has not started
or not ended, a rollout that is not ready, each end the wait with a `note` naming what was waited
for.

## What happens once

FR-055 is met by giving every outside effect a key the outside world can be asked about, and
asking before acting. A step that is repeated after a restart asks, finds the effect there, and
records it.

| Effect | Before acting, the step asks | Acts only if |
|---|---|---|
| Create the repository | `GET /repos/{owner}/{name}` | It does not exist |
| First commit (the template) | Whether `main` exists | It does not |
| Create the change's branch | Whether the ref exists | It does not |
| Record an edit | Whether the branch's head carries `Forge-Edit: <changeId>.<n>` | It does not. The ref is then moved with compare-and-set on the expected parent |
| Set the registry credential | Nothing: it is a `PUT` of the same value | Always safe |
| Deploy to the proving copy | `GET` the service: is its image this commit's? | It is not |
| Replace the running application | The same | It is not |
| Put a version back | The same, for the previous image | It is not |
| Re-apply with new keys (the same image) | The service's generation, against the one recorded on the instance before applying | It has not advanced |
| Expose | The service's `exposed` | It is `false` |
| Move `main` | Whether `main` is already the commit | It is not. Fast-forward only |
| Publish a check's message to a topic | Nothing: the message carries the run token and step, and checks tolerate a duplicate | Always |

Calls to the application during checks are not in this table. A check's changing steps are
repeated if the step is, on the proving copy, on records named by the run token; a repeat is
visible only there. A run that was interrupted is abandoned and run again with a new token.

## WorkspaceEntity

`{ staged: { path → content | deleted }, revision }`. `write_file` and `delete_file` are
commands on it and are idempotent: staging the same content twice changes nothing. A `check`
that produced a commit clears what it committed.

## ConversationEntity and TurnEntity

**Conversation**: `{ id, owner, startedAt, turns[] }`. The agent's session id is the
conversation id, so the model sees the conversation so far.

**Turn** (FR-047, FR-049, the spec's "Question"):

| Field | Notes |
|---|---|
| `id`, `conversationId`, `askedBy`, `text`, `askedAt` | |
| `status` | `pending` → `answered` \| `not-answered` |
| `answer` | The agent's text |
| `basis[]` | `{ tool, what, at }` for each tool call the turn made (FR-037). Written by the tools |
| `proposalId` | When the turn stored a proposal |
| `notAnsweredBecause` | The limit reached, the dependency that was unreachable, or "interrupted" (FR-057) |
| `usage`, `tookMs` | |
| `duringChange` | The change in progress when it was asked, if any |

A turn's `Deadline` timer is set when it is asked. If the turn is still `pending` when it fires,
it becomes `not-answered`. `answered` after that is ignored, so a turn has one outcome.

## SessionEntity

`{ subject, name, roles, accessToken, refreshToken, expiresAt, csrf, pending }`, keyed by a
random id held in an `HttpOnly`, `Secure`, `SameSite=Lax` cookie. `pending` holds the PKCE
verifier, state and return path during sign-in. Tokens are the only credentials the core stores,
they belong to the person, and nothing shows them except the page's "copy my token", to that
person. Sessions end at the provider's session limit and are deleted then.

## Lists instead of views

The list of changes is `InstanceState.changes` (the newest 200), and a builder's conversations are
`OwnerIndexEntity`. Both are exact: a builder who has just confirmed a change or started a
conversation sees it at once, which a view, trailing its writes, would not promise. Both lists are
short.

## Rules that span components

1. A change begins only through `InstanceEntity.beginChange`, and the `ChangeWorkflow` is started
   only after it succeeds.
2. The purpose changes only in `completeChange`, which the workflow calls only after the sweep
   after the replacement has passed (FR-030).
3. `running` changes only in `completeChange` and `abandonChange`, each with the version the
   control plane was last seen to hold ready.
4. The agent's tools are the only writers of `WorkspaceEntity`; the workflow is the only reader
   that turns it into a commit.
5. No entity stores a credential other than `SessionEntity`. Descriptors hold references.
