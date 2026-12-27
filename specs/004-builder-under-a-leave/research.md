# Research: A builder under a leave

Read against ankka `v0.23.0` (`docs/build/acting-for-a-person.md`, `modules/http`) and the core
at `v0.2.0`, on 2026-12-27.

## R1. ankka 0.23.0 verifies the leave token; the core does not

- **Decision**: raise `ankkaVersion` to `0.23.0` and read `request.leave: Option[VerifiedLeave]`.
- **Rationale**: the runtime's `LeaveTokens.leaveOf` verifies the platform's signature, audience
  and expiry, and admits the token only from the service it names (`Caller.Service(project,
  name)` equal to the token's `act.sub`), by the sender's certificate. A check in the core's own
  code could not see the certificate. A request through the gateway, or from another service,
  has `leave == None`.
- **Alternatives**: verifying the platform's JWKS in `Oidc.scala`: it would admit a leave token
  some other service was sent, which the smith's note rules out.
- **Risk**: the first upgrade of ankka in this repository. Its own task, with every suite run
  before anything else changes.

## R2. One more member in the API's access rule

- **Decision**: `CoreAccess.api = Acl.AnyOf(Vector(CoreAccess.acl, Acl.Authenticate(leaveOnly)))`
  for `ForgeApi` alone. `leaveOnly` answers `Allow(Principal(subject, ...))` when `request.leave`
  is present and `Unauthenticated` otherwise. `AuthEndpoint` and `PageEndpoint` keep
  `CoreAccess.acl`.
- **Rationale**: an acting service is `Caller.Service`, which today's rule (gateway or this
  machine) refuses outright. Admitting it through `Acl.Authenticate` is also what makes the
  runtime apply `ActingRules`: a read-only leave opens a `GET` route (the stream is one) and is
  refused on any other with "the leave is read only", before a handler runs and whatever the
  order of the members. A leave that allows anything the runtime has no word for is refused
  everywhere (FR-016). The organization's refusal of acting for people, and the leave's reach,
  are held by the same rules.
- **Alternatives**: admitting `Caller.Service` with `AllowIf` and refusing changing routes in
  each handler: five places to forget, and no runtime check of what the leave allows.
- **Consequence**: the words of that refusal are the runtime's, and the contract states them.

## R3. `Callers` decides by the leave alone

- **Decision**: `Callers.builder` looks at `request.leave` first. Present: the leave decides, and
  neither an `Authorization` header nor a session is read. The order: the acting service is
  listed (403), the leave's issuer equals `FORGE_ISSUER` (403), the directory says builder (403,
  or 503 when it could not be asked). The `Caller` is the person, `actor = Some("project/service")`
  from the leave, `expiresAt` the leave token's.
- **Rationale**: one decision point, as spec 003 made it. Listing is checked before the identity
  provider is asked, so an unlisted service costs no call.
- **A bearer that is a leave token but proved nothing** (another sender, the gateway, expired,
  malformed) has no `leave`; it falls to the token path, fails the identity provider's
  verification, and is answered `401 the token was refused`, as any bearer the core does not
  know.

## R4. `FORGE_ACTING_SERVICES`, apart from `FORGE_ACTORS`

- **Decision**: a second variable, entries `project/service`, each part
  `[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?`, separated by commas. Unset: no leave is admitted.
- **Rationale**: an actor entry cannot hold a slash and an acting service entry must, so the two
  lists cannot name the same thing (FR-005), and a reader of the configuration sees which is
  which.
- **Alternatives**: one list with a prefix (`service:meetings/smith`): one variable, but a
  mistyped prefix silently becomes an actor's client id.

## R5. The identity provider is asked through Keycloak's admin API, as the core's own client

- **Decision**: the core takes a token for itself with the client-credentials grant
  (`FORGE_OIDC_CLIENT`, `FORGE_OIDC_CLIENT_SECRET`, the token endpoint `Oidc` already uses), kept until 30
  seconds before it expires, and asks:
  - `GET {admin}/users/{subject}`: `404` is "not known"; `enabled: false` is "not a builder";
  - `GET {admin}/users/{subject}/role-mappings/realm/composite`: the person's effective realm
    roles; the builder role among them is "a builder".
  `{admin}` is `FORGE_OIDC_BACKCHANNEL` with `/admin` before the realm's path, asked with the
  forwarded headers and the trust `Oidc` already uses; the subject is URL-encoded.
- **Rationale**: decided by the person: the identity provider stays the one place a builder is
  made, and the core's own client holds the standing (no new secret). Composite mappings, since a
  role may come through a group or another role, as it does in the person's own token. `enabled`
  must be read: a disabled person keeps their roles and can no longer sign in, and a leave
  outlives their sign-in.
- **The hand step**: on the core's client, turn on service accounts and give its service account
  the `view-users` role of `realm-management`. Keycloak offers nothing narrower that reads
  another person's role mappings; it also reads profiles, which the core does not ask for
  (FR-012).
- **Alternatives**: a second client (declined by the person); the user-info endpoint (needs the
  person's own token, which is what a leave avoids); token exchange (off by default in Keycloak,
  and again a token of the person's).

## R6. Remembering, and failing closed

- **Decision**: `BuilderDirectory.isBuilder(subject)` answers `Builder`, `NotBuilder`,
  `Unreachable` or `NotAllowed`. `Builder` and `NotBuilder` are remembered for each subject for
  60 seconds on an injected clock. `Unreachable` (no answer, a 5xx, a timeout of 5 seconds) is
  never remembered and never replaced by an older answer: 503. `NotAllowed` (the identity
  provider answers the core's client 401 or 403) is remembered for 5 seconds: 403, saying the
  instance may not ask.
- **Rationale**: the person's answers: a new call refused within a minute of a withdrawal;
  refused until the identity provider answers. A stream is not ended early; its token's five
  minutes bound it.
- **At start**: when acting services are listed, the core tries the grant once and logs a
  warning, naming the hand step, if it is refused or the identity provider cannot be reached. It does not stop: the page and actors work
  without it (FR-011).
- **Bound on memory**: entries older than 60 seconds are dropped when the map is next written,
  and the map holds at most 1,000 subjects.

## R7. The stream

- **Decision**: no change to `ChangeStream`. `Caller.expiresAt` is the leave token's expiry, and
  the stream of spec 003 ends at it. The acting service follows again with `?after=<n>`.
- **Rationale**: FR-018 is spec 003's FR-019 and FR-022 with another kind of token.

## R8. Every scenario is a test named for it

- **Decision**: `LeaveAccessSuite` for `leave-access.feature`, and four tests added to
  `ChangeStreamSuite`. The fixture signs leave tokens with a key the runtime is told to trust
  (`ankka.machines.*`), so that it can make faulty ones, and
  `testKit.asCaller(Caller.Service(...))` says which service sent a request.
- **What a test here cannot prove**: that the platform compares a certificate. The two scenarios
  about the sender are tested as the core sees them: a request from another service, or from the
  gateway, carrying a leave token, is refused. The comparison itself is ankka's, tested there.
- `TestIdentity` gains the grant and the two admin routes, a switch to stop answering, and one
  to refuse the core's client.

## R9. The leave token in logs and answers

- **Decision**: the core never reads the leave token's text: it reads `request.leave`. Refusals
  name the acting service (from the leave, at most 127 characters by its pattern) and never the
  person's subject or any part of a token. The directory logs a failure with the status and no
  token, neither the person's nor its own.

## R10. Documentation

- `docs/reference/core-api.md`: the third way in, its refusals, and what it opens.
- `docs/build/follow-a-change.md`: following a change over several leave tokens.
- `docs/reference/configuration.md`: `FORGE_ACTING_SERVICES`.
- `docs/concepts/roles-and-access.md`: an acting service beside an actor; a withdrawn role under
  a leave.
- `docs/deploy/identity-provider.md` and `deploy/identity-provider.md`: the hand step.
- `docs/reference/glossary.md`: platform, leave, leave token, acting service.
- `plugin/skills/**/references/**`: regenerated.

## Open with the platform, not decided here

- **An instance in an organization the person is not a member of.** The runtime refuses a leave
  that names organizations when this service's is not among them. Whether a builder who is no
  member can give the smith a leave that reaches an instance is one of the questions the smith
  put to ankka. Nothing in the core can change the answer.

## Checked against a real Keycloak

26.7.4, the version ankka installs, set up as `deploy/identity-provider.md` says (2026-12-27):
without `view-users` both admin routes answer 403; with it they answer, with no mapper added to
the client. A role held through a group is in the composite list. A disabled person keeps their
roles and reads `enabled: false`. An unknown subject is 404.

## Analysis

The design first recorded "analyze reported nothing above LOW" with no analysis report behind it.
That was wrong. The analysis was run at the start of the build and found:

- **I1 HIGH**, the template and guidance left on 0.22.0 against `core/build.sbt`'s rule. The
  person chose to upgrade all of them together.
- **I2 HIGH**, the admin address derived from the public issuer. The person chose the in-cluster
  address, and `FORGE_IDP_ADMIN_URL` was dropped.
- **I3 HIGH**, the contract gave the core's words for refusals the runtime makes first. The
  person chose to state the runtime's words.
- **U1 MEDIUM**, the test kit's desk cannot make a faulty leave token, nor one that allows more
  than reading. The fixture signs its own (T003); R8's `testKit.leaves` is not used.
- **I4 LOW**, a wrong variable name. Fixed.

A second round, on the corrected files, found nothing above LOW: every requirement and buildable
success criterion maps to a task (FR-001 to FR-007 and FR-013 to FR-017 in T004 to T008; FR-008 to
FR-012 in T009 to T012; FR-018 in T013; FR-019 in T006 and T009). LOW: few tasks cite those
numbers.

## Design finished

2026-12-27: analyze reported nothing above LOW, in the second round above.

## Found during implementation

- **An instance that already has an application.** Raising the template changes its protected
  files, and `docs/contributing/platform-upgrade.md` says what follows: every later change of such
  an instance fails until the new protected files are committed to its repository by hand. The
  pull request says so under its risks.
- **A first full run was on the wrong release.** The build tool's server had not reloaded the
  build, so the suites run after the upgrade ran on ankka 0.22.0. The compiler showed it when the
  leave's types were missing. Everything below was run after a reload, with 0.23.0 on the class
  path.
- **A provider that hangs.** A request's own time limit ends with its headers, so a body that never
  comes would hold a call for good. `Oidc` now bounds the whole answer, for sign-in as well.
- **Calls that arrive together.** Calls about one person share the question already open, rather
  than each waiting out a provider that does not answer.

## What was verified

On 2026-12-27, on ankka 0.23.0: all 29 core suites; every scenario the spec names has a test of its
name (21 of 21); the checker, `0 findings`; the documentation build and check, no problems; the
template's lint and tests, and the Builder's examples.

Against a real Keycloak 26.7.4, before the code was written: the admin routes, the role
`view-users`, a role held through a group, a disabled person, an unknown subject. After
the review, `BuilderDirectory` itself was run against the same release, at the root and under
`/auth`, with and without `view-users`: every person was judged rightly.

Not verified: the platform's comparison of the sender's certificate with the service a leave token
names (the test kit names the sender by a header); a leave whose giver is not a member of the
instance's organization; quickstart.md's "By hand" part, which needs an installation.
