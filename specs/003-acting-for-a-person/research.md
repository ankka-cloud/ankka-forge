# Research: Acting for a person

Decisions the plan rests on. Each was checked against the core at `main` of 2026-12-26 and
ankka 0.22.0's sources and guides.

## R1. The actor is the token's `azp` claim; the audience stays the core's client

**Decision**: A bearer token is held to the checks `Oidc.verifyAccessToken` already makes:
RS256 signature by the realm's keys, the configured issuer, the core's client id
(`FORGE_OIDC_CLIENT`) in `aud`, `sub` and `exp` present, 60 seconds of skew. The actor is the
token's `azp` (authorized party): the client the identity provider issued the token to. `Identity`
gains `actor: Option[String]` (from `azp`) and `expiresAt: Instant` (from `exp`). A token with no
`azp` names no actor.

**Rationale**: `azp` is a standard OpenID Connect claim and Keycloak, the family's identity
provider, sets it on every access token. The identity provider states it, the caller cannot, which
is what FR-005 asks. Requiring the core's audience means a token issued to the smith for some
other service is not accepted here ("not meant for this instance", FR-004); the installer adds an
audience mapper to the actor's client, which the deployment page documents.

**Alternatives considered**: the `act` claim of OAuth token exchange (RFC 8693): the right shape
for delegation, but it needs token exchange enabled and configured per client pair in the identity
provider, and the hands-free install that would do that is out of scope. A header or body field
naming the actor: the caller's own claim, refused by FR-005. The platform's own bearer
verification (`Acl` with an authenticated rule, as the application uses since spec 002): the
core's routes must also admit a session with no token, and spec 001's R8 already put the decision
in the handler.

## R2. `FORGE_ACTORS` lists the admitted actors

**Decision**: `FORGE_ACTORS` is a comma-separated list of client ids, each matching
`[A-Za-z0-9][A-Za-z0-9._-]{0,63}`. Unset or empty: no actor is admitted, and no bearer token opens
the core. A malformed entry, or an entry equal to `FORGE_OIDC_CLIENT`, stops the core at start
with the other configuration problems. It is not a secret and sits in the descriptor's plain
environment.

**Rationale**: the clarified FR-005. Refusing the core's own client keeps "at the page" and
"through an actor" apart: the token the page can read at `/auth/token` has `azp` equal to the
core's client, and must not become a way to act with no CSRF value and be recorded as an actor.

**Alternatives considered**: a route to change the list: it would need a role above builder,
which the forge does not have. A realm role on the client: possible, but it makes the list live in
the identity provider, where the installer of an instance may not be able to see it.

## R3. One decision per call, in the handler

**Decision**: `forge.access.Callers` decides who is calling, returning a `Caller` (data-model.md).
If the request has an `Authorization` header, the call is decided as a token and the session
cookie is not read: the scheme must be `Bearer` (case-insensitive), and any other scheme is
refused as a token that cannot be verified. A request with no `Authorization` header is decided by
the session, as `Sessions.builder` does today, CSRF value included. Refusals:

| Case | Status | Words |
|---|---|---|
| Token expired | 401 | `the token has expired` |
| The core's client not in the token's audience | 401 | `the token is not for this instance` |
| Token malformed, wrong issuer, bad signature | 401 | `the token was refused` |
| Identity provider's keys unreachable | 401 | `the token could not be checked` |
| Token names no actor | 403 | `the token names no actor` |
| Actor not listed | 403 | `this instance does not admit the actor <azp>` |
| Person without the builder role | 403 | `you do not have the builder role` (as today) |
| `Authorization` with another scheme | 401 | `the token was refused` |

Order: verify, then actor, then role. The roles are read from the token itself, never refreshed:
a withdrawn role is honoured for at most the token's life. The token is not kept in any entity
and not passed to any component; the library's failure message is not echoed (it can quote
claims), and nothing logs the header.

**Rationale**: FR-003, FR-004, FR-006, FR-008, FR-009. One function for both ways in means no
route can forget one of them.

**Alternatives considered**: falling back to the session when the token is refused: rejected by
the spec's edge case, and it would let a page carry a bad token with no effect noticed.

## R4. `Acting` is an optional value on the four records that name a person

**Decision**: `Acting(actor: String, reference: Option[String])`. It is added as
`acting: Option[Acting] = None`, last, to: `ChangeEvent.Began`, `BeginRecord`, `ChangeRecord`;
`ChangeEvent.CancelRequested`, `CancelRequest`; `ProposalEvent.Confirmed`,
`ProposalEvent.Discarded`, `Confirm`, `Discard`, `ProposalState`; `Ask` (and so
`TurnEvent.Asked`) and `Turn`. `StartChange`, the workflow's input, carries it to `BeginRecord`.
Serializer manifests are unchanged.

**Rationale**: the codecs are jsoniter-scala's, through `Codecs.serializer`; an `Option` field
with a default decodes as `None` when the stored JSON has no such field, so events written before
this feature read as acts made at the page (FR-026). `StoredEventsSuite` proves it with literal
JSON of each event as specs 001 and 002 wrote it. One value, not two fields, so "a reference
without an actor" cannot be represented.

**Alternatives considered**: new event cases (`BeganThroughActor`): doubles every handler for no
gain. A separate audit entity: the record would not be "beside" who confirmed, and reading a
change would take two calls.

## R5. The reference travels in the body

**Decision**: `POST /api/proposals/{id}/confirm`, `…/discard` and `/api/changes/{id}/cancel` take
an optional JSON body `{ "reference": "…" }`; `POST /api/conversations/{id}/messages` takes
`reference` beside `text`. No body, an empty body and `{}` all mean no reference: the routes
decode the body with a `FromBody` of their own that treats empty as `{}`, so the page's present
calls, which send none, keep working. Rules, in `Acting.scala`, applied in the handler before
anything is persisted: trimmed; empty after trimming is none; at most 500 Unicode code points,
else `400 a reference is at most 500 characters`; given on a call with no actor,
`400 a reference needs an actor`; confirming through an actor with none,
`400 an actor needs a reference to confirm`. Any `actor` field in a body is ignored: the record's
actor is the caller's.

**Rationale**: FR-010, FR-012, FR-013. A body carries any text; a header would restrict it to
ASCII and a query parameter would put a person's words in gateway logs.

## R6. The stream is an `sseEvents` route over a polling source

**Decision**: `GET /api/changes/{id}/steps?after=<n>` (default 0), needing what reading the
change needs. The handler decides the caller, reads the change once (404 when there is none),
reads `after`, and returns a Pekko `Source[SseEvent, ?]` built by `ChangeStream`:

- every 500 ms, ask `ChangeEntity.since(last)`;
- send each stage reached that has not been sent and each step above `last`, merged in the order
  they happened, and advance `last`. The change's record keeps the stages (`stages`, data-model.md),
  each with the number of the last step before it, so none is skipped however short;
- on the first read the stages sent are those reached at or after step `after`; when there is none,
  the latest one;
- `done`, `failed` and `cancelled` are never sent as stages: the outcome carries them;
- when the change has ended, send the outcome and complete;
- when 15 seconds pass with nothing sent, send `SseEvent.heartbeat`;
- complete at the token's `exp` for a caller with a token, and after 60 minutes for a session;
  a follower follows again with the last step it has.

Each event is named (`stage`, `step`, `outcome`) and carries one JSON object, sent with
`SseEvent.json`. The heartbeat is ankka's own named event.

**Rationale**: ankka 0.22.0 serves server-sent events from an endpoint with `sse` and
`sseEvents`; an entity refuses a streaming call, so the endpoint is where the stream is made. Reading every 500 ms meets SC-003 with room, costs one entity
query per follower per tick on an instance with a handful of followers, and needs no new
component. Resuming by `after`, as the polling route does, gives FR-019 without event ids, which
the SDK does not expose. An hour is longer than a change's limit of 45 minutes.

The stages are added to `ChangeRecord` from `Began` and `StageEntered`, which are already stored: no
event changes. Comparing the current stage between reads instead was rejected by the person
(2026-12-26): a stage shorter than a tick would be skipped, against FR-018.

**Alternatives considered**: a view of steps with a watched query: a new component and a second
copy of every step, for one entity's stream. A WebSocket: two-way, which nothing needs. Pushing
from `ChangeEntity`: the SDK has no subscription to an entity's events from an endpoint. A cap on
open streams: not added; only builders can open one, and each costs one read per tick.

## R7. The page shows the record and keeps polling

**Decision**: `app.js` adds "through `<actor>`" and, when present, the reference as text to the
places that show who confirmed, cancelled and asked, and to the list of changes. It keeps its
two-second polling and sends no body where it sends none today.

**Rationale**: FR-014, FR-023, SC-006. The page builds text with `textContent`, so a reference is
never read as markup.

## R8. Every scenario is a test named for it

**Decision**: three munit suites on `ForgeFixture`, one per feature file, each test named exactly
as its scenario (an outline's rows are `name: row`). `TestIdentity.token` gains
`azp: Option[String]`; a small bearer client beside `Browser` sends the token and no cookie. The
stream's tests read the response as lines with the JDK's HTTP client.

**Rationale**: the features are not executed by a Gherkin runner in this repository; the names
are the trace from a scenario to the code that proves it, and the review checks one against the
other.

## R9. The token in logs and answers

**Decision**: no code path logs a request's headers; refusal bodies use the fixed words of R3.
`ActorAccessSuite` asserts that each refusal's body does not contain the token, and
`CredentialsSuite`'s scan of what the core stored after a full change through an actor is extended
to the token used.

## R10. Documentation

**Decision**: `docs/reference/core-api.md` (access, bodies, the stream, the record's shape),
`docs/reference/configuration.md` (`FORGE_ACTORS`), `docs/reference/glossary.md` (actor,
reference, follower), `docs/concepts/roles-and-access.md` (an actor is not a builder),
`docs/build/follow-a-change.md` (the stream), `docs/deploy/identity-provider.md` and
`deploy/identity-provider.md` (a client for an actor, with the core's audience). The copies under
`plugin/skills/` are regenerated by the documentation tool, never edited. `deploy/service.json`
is unchanged: `FORGE_ACTORS` is unset by default.

## Found during implementation

- 2026-12-26: the design said a service could send only unnamed text events, and framed each object
  as JSON within a JSON string. ankka 0.22.0 has `SseEvent.json(name, value)`. Asked, the person
  chose named events with plain JSON data; R6 and contracts/core-api.md say so.
- `Startup` begins again a change that was confirmed and not started, from the proposal: it passes
  the proposal's `acting` on.
- `GET /api/proposals/{id}` did not answer `decidedBy`, which the contract names; it does now.
- 2026-12-26, from the review: one answer for every token that cannot be verified did not say why
  (FR-008). Asked, the person chose to say which for an expired token and a wrong audience, once the
  signature is good; R3 and contracts/core-api.md say so.

## Design finished

2026-12-26: analyze reported nothing above LOW, in its third round. This section was first written
after the first round's remediations, before a second report had been produced; the second round,
run at the start of the build, found one high and two medium findings, settled above.
