# Research: The Application Is Written in Rust

Decisions taken while building, each with what was considered and why it was left.

## R1. The fixed parts are a crate, and the only way to a route

**Decision**: `application-template/forge/` is a workspace crate. The agent implements `forge::Api`
and is given `forge::App` with `register` (a component) and `api` (an API). `forge` builds the
platform's endpoints from that.

**Why**: in TypeScript the fixed parts wrapped the SDK's route builders and a test checked that
every route used them. In Rust the type system can carry it: the application's `components`
function receives a value with no method that accepts a platform endpoint, so a route outside the
check is not a failing test but a compile error.

**Kept anyway**: the guard test, which reads what the service declares (each endpoint's rule, each
route's, MCP endpoints, topics) and runs in `src/main.rs` on every commit and again when the
process starts. The guarantee does not rest on the builder alone.

**Considered**: a procedural macro over the SDK's `Endpoint`. More to protect, and it would still
need the test.

## R2. The platform verifies tokens; each route has two paths

**Decision**: a route declared through `forge::Routes` is given to the platform twice with one
handler. At its own path the endpoint's rule is `Authenticated`. Under `/_forge/call` on the
forge's own endpoint the rule is `Callers([service(core)])`.

**Why**: the SDK's principal is present only on a route with the authenticated rule, and that rule
admits nothing without a verified token. The core has its service identity and no person's token,
so it cannot call such a route. A rule that admits both is not offered to an HTTP endpoint. Two
paths give each caller the rule that fits it, and the platform, not the application, refuses
everyone else.

**What the check still decides**, after the platform: a person must come through the gateway, from
the issuer named `users`, with the application-user role, on the running application only. The
core may read, on either deployment. A stand-in user is honoured on the proving copy only.

**Considered**: verifying the token in the process, as the TypeScript check did. It needs a JWT
crate and keys carried by the core, and it runs beside code the agent wrote. Decided against in
the specification's clarifications.

**A consequence**: a WebSocket route and a route that reads a streamed request are not offered by
`forge::Routes`, so an application cannot have one. Stated in the limitations.

## R3. The probe

**Decision**: the core calls every route the version reports, at its own path, with no token and
no header, and requires `401`.

**Why**: this is what a stranger's request looks like, and the platform answers it before the
application is asked. The TypeScript probe needed a header to make the check treat the core as a
stranger, and accepted `400` because the platform decoded a body before the handler ran. Neither
applies: the rule is applied before the process is asked.

## R4. The issuer, and no keys in the core's hands

**Decision**: the descriptor sets `ANKKA_AUTH_ISSUERS=users` and, for it, the issuer
(`FORGE_ISSUER`), the audience (`FORGE_OIDC_CLIENT`), the keys' address under
`FORGE_OIDC_BACKCHANNEL`, the service authority's certificate as the trust for that address, and
`TYP=Bearer`. `KeysRefresh`, its entity state and its start-up arm are removed.

**Why**: the sidecar fetches keys when a token first needs them and again when a token names a key
it does not hold. The core no longer re-applies the application when keys change.

**Why the in-cluster address**: feature 001's research found that on a local installation a
service cannot resolve the provider's public name. The core already reaches the provider at the
back channel, trusting the service authority; the sidecar holds the same authority.

**Why `TYP`**: the TypeScript check refused a token whose type was not an access token, so that an
ID token could not be presented in its place. The platform's setting keeps that.

**Not verified** on an installation.

## R5. Fixed dependencies, one compiler, no `unsafe`

**Decision**: `ankka`, `forge`, `serde`, `serde_json`. `Cargo.toml`, `Cargo.lock` and
`rust-toolchain.toml` are protected. `unsafe_code = "forbid"` for the application's crate.

**Why these**: they are what a service that stores records and serves JSON uses. The agent cannot
add a crate, because it cannot write the lockfile and the workflow builds `--locked`.

**What this costs**: no HTTP client, no date library, no regular expressions, no hashing. Each is
a request the Conversation agent leaves out with the reason. Widening the list is a later
decision, made with what applications turn out to need.

**Why one compiler**: lint warnings are errors. A newer compiler's new lint would fail a commit
that changed nothing.

## R6. The workflow

**Decision**: `cargo clippy --workspace --all-targets --features slow --locked -- -D warnings`,
`cargo test --workspace --features slow --locked`, then the image. No `cargo fmt --check`.

**Why no formatting**: the agent cannot run a formatter, and would fail on whitespace. From the
clarifications.

**Compile time**: the image compiles the dependencies and the `forge` crate in a layer before the
application's source is copied, and both jobs cache (`Swatinem/rust-cache`, and the image build's
`type=gha` cache). Measured locally: 72 seconds from nothing, 46 with the layer kept. Not measured
on GitHub.

## R7. The failure report

**Decision**: from a job's log, keep each compiler diagnostic from its `error` line to the blank
line that ends it, once, and each test program's `failures:` block to its result line. With
neither, the end of the log.

**Why**: a Rust diagnostic carries the file, the line, the source and often the fix. It is the
account the agent can act on, and it is long, so cargo's summaries and repeats are dropped to keep
it within the tool result.

## R8. What a core does with a TypeScript application

Nothing. No instance runs one. The template version in `/_forge/spec` is `2`.
