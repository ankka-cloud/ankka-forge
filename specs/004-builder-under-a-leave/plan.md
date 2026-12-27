# Implementation Plan: A builder under a leave

**Branch**: `004-builder-under-a-leave` | **Date**: 2026-12-27 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/004-builder-under-a-leave/spec.md`

## Summary

The core's API admits a third kind of caller: a listed acting service carrying a leave token of
a person the identity provider says is a builder. It opens every route that only reads, the
stream included, and nothing that changes anything. The two ways in that exist stay as they are.
The core stays one Scala ankka service. The application's template and the Builder's guidance
move to ankka 0.23.0 with it, as `core/build.sbt` asks, and change in nothing else.

The approach, from [research.md](research.md):

- **ankka 0.23.0.** The runtime verifies a leave token, checks that the service it names sent
  it, and hands the route a `VerifiedLeave`. The core does not parse a leave token itself (R1).
- **The API's access rule gains one member**: `Acl.AnyOf(CoreAccess.acl, Acl.Authenticate(...))`,
  whose second member admits a request that carries a verified leave. That is what makes the
  runtime hold the request to a read-only leave: `GET` routes open, every other is refused before
  a handler runs. The sign-in and page endpoints keep the old rule (R2).
- **`Callers` decides, as for a token**: a request with a verified leave is decided by the leave
  alone, in this order: the acting service is listed, the leave's issuer is the instance's, the
  person is a builder (R3).
- **`FORGE_ACTING_SERVICES`** lists `project/service` entries, apart from `FORGE_ACTORS`. A
  slash is in every acting service and in no actor, so neither can be taken for the other (R4).
- **`BuilderDirectory`** asks Keycloak's admin API, as the core's own client, whether the person
  may sign in and holds the builder role. An answer is used for 60 seconds; a failure is never
  used as an answer (R5, R6).
- **The stream needs nothing new**: a `Caller` made from a leave carries the leave token's
  expiry, and the stream of spec 003 already ends with it (R7).
- **Every scenario is a munit test named for it** (R8).

## Technical Context

**Language/Version**: Scala 3.9.0 on JDK 21 (the core).

**Primary Dependencies**: ankka 0.22.0 → **0.23.0** (`ankka-{sdk,runtime,http,agent,testkit}`);
`nimbus-jose-jwt`, already present; the JDK's `HttpClient` for the identity provider, as
`Oidc.scala` uses it. No new library.

**Storage**: none new. Nothing is recorded by a read; the remembered answers are in memory.

**Testing**: munit through `sbt test` in `core/`, on `ForgeFixture` and `TestIdentity`, with the
test kit's `leaves` and `asCaller`; the checker (`speckit-bdd check`).

**Target Platform**: an ankka 0.23 installation (Kubernetes). An acting service reaches the core
as one service calls another, inside the cluster.

**Project Type**: web service with one served page.

**Performance Goals**: the identity provider is asked at most once a minute for each person a
leave is in use for; a call whose answer is remembered adds no network call.

**Constraints**: nothing admitted that was refused before, other than a listed acting service
with a builder's leave (SC-005); no answer about a person older than 60 seconds is used (FR-009,
FR-010); a leave token is in no entity, step, answer or log line (FR-019); calls to the identity
provider time out in 5 seconds.

**Scale/Scope**: one instance, a handful of builders and acting services. About 5 source files
changed and 1 added in `core/`, 2 test suites added and 2 extended, 7 documentation pages.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

`.specify/memory/constitution.md` is the unfilled template: the project has ratified no
principles, so there are no gates to evaluate. The plan holds itself to what the repository
states: the rules of earlier specs this feature touches (001 FR-058 and FR-059, no credential in
anything stored or shown; 003 FR-025, nobody gains what they could not do), Conventional Commits,
and the checks in `.github/workflows/ci.yml`.

Re-checked after Phase 1: no change. A leave opens only reads; the core's client secret gains one
use and is still never stored or shown.

## Project Structure

### Documentation (this feature)

```text
specs/004-builder-under-a-leave/
├── plan.md              # this file
├── research.md          # R1 to R10
├── data-model.md        # Caller under a leave, the directory's answers, the configuration
├── quickstart.md        # how to see it work, by test and by hand
├── contracts/
│   ├── core-api.md      # what changes in the core's HTTP interface
│   └── configuration.md # FORGE_ACTING_SERVICES, and what the identity provider must allow
└── tasks.md             # /speckit-tasks
```

### Source Code (repository root)

```text
core/build.sbt                        # ankkaVersion 0.23.0
application-template/, tools/, .github/workflows/docs.yml, core/src/main/resources/guidance/  # 0.23.0
core/src/main/scala/forge/
├── Config.scala                      # actingServices: Set[ActingServiceName]
├── access/
│   ├── Callers.scala                 # a request with a verified leave is decided by it
│   ├── BuilderDirectory.scala        # new: asks the identity provider, remembers 60 seconds
│   └── Oidc.scala                    # the token endpoint, for the core's own client
├── api/
│   ├── AuthEndpoint.scala            # CoreAccess gains `api`, the rule with the leave member
│   └── ForgeApi.scala                # uses CoreAccess.api; handlers unchanged
├── platform/Startup.scala            # says at start when leaves are listed but cannot be served
└── Wiring.scala                      # builds the directory

core/src/test/scala/forge/
├── fakes/TestIdentity.scala          # the admin routes and the client-credentials grant
├── fakes/ForgeFixture.scala          # a client that calls as a service with a leave
├── api/LeaveAccessSuite.scala        # new: features/core/leave-access.feature
├── api/ChangeStreamSuite.scala       # the four leave scenarios of change-steps.feature
├── access/BuilderDirectorySuite.scala # new: remembering, failures, the clock
└── ConfigSuite.scala                 # FORGE_ACTING_SERVICES is read and refused when bad

features/core/{leave-access,change-steps}.feature   # written by the spec
GLOSSARY.md                                         # written by the spec

docs/reference/{core-api,configuration,glossary}.md
docs/concepts/roles-and-access.md
docs/build/follow-a-change.md
docs/deploy/identity-provider.md
deploy/identity-provider.md
plugin/skills/**/references/**        # regenerated by `uv run --project tools/docs docs build`
```

**Structure Decision**: the feature lives in the core's access package and the one access rule
of its API. One file is new (`BuilderDirectory.scala`); no handler changes, because the runtime
refuses a changing route under a leave before a handler runs.

## Complexity Tracking

No constitution gates, so no violations to justify.
