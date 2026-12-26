# Data model: Acting for a person

Nothing new is stored on its own. One value is added to records that exist, and one value
describes a caller for the length of a call.

## Acting (stored)

Who an act was made through, when it was not made at the page.

| Field | Type | Rule |
|---|---|---|
| `actor` | text | The token's `azp`; one of the instance's listed actors at the time of the act |
| `reference` | text, optional | Trimmed, 1 to 500 Unicode code points; kept as given; never interpreted |

`acting` absent means the act was made at the page. A reference cannot exist without an actor.

## Where `acting` is recorded

Each is `Option[Acting]`, defaulting to none, added last; an event stored before this feature
decodes with none (research.md R4).

| Act | Event | State, as the API answers it |
|---|---|---|
| Confirming a proposal | `ProposalEvent.Confirmed(changeId, by, at, acting)` | `ProposalState.acting` |
| | `ChangeEvent.Began(…, confirmedBy, …, acting)` | `ChangeRecord.acting`, beside `confirmedBy` |
| Discarding a proposal | `ProposalEvent.Discarded(by, at, acting)` | `ProposalState.acting` |
| Cancelling a change | `ChangeEvent.CancelRequested(by, at, acting)` | `ChangeRecord.cancel.acting` |
| Asking a question | `TurnEvent.Asked(Ask(…, acting))` | `Turn.acting`, beside `askedByName` |

Commands that carry it: `Confirm`, `Discard`, `BeginRecord`, `StartChange` (the change
workflow's input), `CancelRequest`, `Ask`. The change workflow's own stored state carries it too,
between `StartChange` and `BeginRecord`; a workflow started before this feature has none.

**Rules**

- A proposal is decided once, so `ProposalState.acting` is the acting of the decision that
  stands. Confirming a confirmed proposal again answers the same change and writes nothing: the
  first record stays (FR-015).
- A change is cancelled once; a second request writes nothing.
- Confirming with `acting` present needs `acting.reference` present (FR-010). The handler refuses
  before any entity is called.
- `ChangeSummary`, the list's row, gains `acting`.

## StageReached (stored in `ChangeRecord.stages`)

| Field | Type | Rule |
|---|---|---|
| `stage` | text | A stage that is not an end |
| `at` | instant | When it was reached |
| `afterStep` | number | The last step recorded before it; 0 when none |

Built when `Began` (as `preparing`) and `StageEntered` are applied. No event changes. A record
restored from a snapshot taken before this feature lists only the stages reached since.

## Caller (not stored)

Who is calling the core, decided once per call by `forge.access.Callers` (research.md R3).

| Field | Type | From a session | From a token |
|---|---|---|---|
| `subject` | text | the session's | the token's `sub` |
| `name` | text | the session's | the token's `name`, else `preferred_username`, else `sub` |
| `roles` | set of text | the session's, refreshed | the token's `realm_access.roles` |
| `actor` | text, optional | none | the token's `azp`, listed in `FORGE_ACTORS` |
| `expiresAt` | instant, optional | none | the token's `exp` |

A changing call from a session needs the CSRF value; from a token it does not. `acting` for an
act is `caller.actor` with the call's reference.

## Configuration

`Config.actors: Set[String]`, from `FORGE_ACTORS` (contracts/configuration.md).

## A change's stream (not stored)

What a follower receives, in order, each derived from `ChangeRecord` (contracts/core-api.md):

| Event | When | Carries |
|---|---|---|
| stage | every one reached, in order with the steps; never `done`, `failed` or `cancelled` | the stage |
| step | once each, in the order of `n`, above the follower's `after` | the `Step` |
| outcome | once, when the change has ended; the stream then ends | the `Outcome` and `endedAt` |
| heartbeat | after 15 seconds with nothing sent | nothing |

## State transitions

None is added. A proposal is still open, confirmed or discarded; a change still moves through its
stages to one outcome. This feature records how an act was made, and changes no rule about
whether it may be.
