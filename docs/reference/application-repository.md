---
title: The application repository
description: What is in the repository an instance creates, which paths are protected and which the agent writes, how branches and commits are used, what the workflow does, and the access check's contract.
kind: reference
languages: [rust]
related: [concepts/roles-and-access.md, deploy/github.md, contributing/platform-upgrade.md]
---

# The application repository

The application is one Rust ankka service in one private GitHub repository, created by the core from
a template it carries and written only by the core. The template is the platform's Rust project
template with the forge's fixed parts added as a crate, `forge`. A developer who has never used the
forge can clone it, test it and deploy it by hand by following its README.

## Layout

**P** protected: written by the core from its template, never by the agent. **A** agent: the only paths
the agent's tools accept. **C** core: written by the core for each change.

| Path | Owner | What it is |
|---|---|---|
| `.github/workflows/ci.yml` | P | Lint, test, then build and push the image. The only workflow |
| `forge/src/access.rs` | P | The access check: who may call, decided from what the platform established |
| `forge/src/api.rs` | P | `Api`, `Routes` and `App`: the only way the application has a route |
| `forge/src/guard.rs`, `forge/src/spec.rs` | P | What the guard test refuses, and the `/_forge/spec` document |
| `forge/src/topics.rs` | P | `topic(name)`: the topic name for this deployment |
| `forge/src/testing.rs` | P | Calling the application in a test, as a named user |
| `forge/tests/**` | P | The access check's and the guard's own tests |
| `src/main.rs` | P | The entry point: `forge::run(application::components)`, and the guard test |
| `Cargo.toml`, `Cargo.lock` | P | Fixed dependencies: `ankka`, `forge`, `serde` and `serde_json`. `unsafe` code is forbidden |
| `rust-toolchain.toml` | P | The compiler every build uses |
| `Dockerfile`, `.dockerignore`, `.gitignore`, `docker-compose.yml` | P | As the platform's template, with the `forge` crate added |
| `service.json` | P | A descriptor for deploying by hand; the core does not use it |
| `README.md` | P | How to test, run and deploy by hand |
| `PURPOSE.md` | C | The purpose this version was built to, and its acceptance checks |
| `src/lib.rs` | A | `pub fn components(app: forge::App) -> forge::App`: every component and API |
| `src/**` but `src/main.rs`, `tests/**` | A | The application and its own tests |

There is no deploy workflow and no credential for an installation in the repository.

## Branches and commits

- `main` holds the source of the running version. It moves only by fast-forward, only when a change is
  done.
- `change/<changeId>` holds one change's work, branched from `main`. A failed or cancelled change leaves
  its branch as it was.
- A change's first commit is the core's and records the proposed purpose in `PURPOSE.md`. Every later
  commit is one attempt by the agent, with the agent's message and the trailer `Forge-Edit:
  <changeId>.<n>`.
- The repository's first commits are GitHub's initial commit and the template, `The forge's template`.

## The workflow

On every push to any branch:

1. Job `test`: `cargo clippy --workspace --all-targets --features slow --locked -- -D warnings`, then
   `cargo test --workspace --features slow --locked`. A compiler or lint warning fails the job.
   Formatting is not checked. The tests are `forge`'s and the application's, including the tests that
   start Postgres and the real ankka sidecar in Docker.
2. Job `image`, after `test`, with `packages: write`: build and push
   `ghcr.io/<owner>/<repository>:<commit sha>`. The image holds the compiled service and nothing else
   to run.

A commit is deployable when its run concluded `success`; its image is the one tagged with its SHA.

The dependencies are compiled in an image layer of their own, and both jobs keep a cache between
runs, so a commit that changes only the application's source does not compile the dependencies again.

## The `forge` crate

```rust
use ankka::prelude::*;
use forge::{Api, Routes};

pub struct ItemApi;

impl ItemApi {
    async fn get(request: &Request) -> Result<Item, HttpProblem> { /* ... */ }
    async fn receive(request: &Request, body: Receive) -> Result<Done, HttpProblem> { /* ... */ }
    async fn look_up(request: &Request) -> Result<String, HttpProblem> { /* ... */ }
}

impl Api for ItemApi {
    const ID: &'static str = "ItemApi";
    const PREFIX: &'static str = "/items";

    fn routes() -> Routes<ItemApi> {
        Routes::new()
            .get("/{itemId}", ItemApi::get)
            .post("/{itemId}/stock", ItemApi::receive)
            .get("/{code}/target", ItemApi::look_up)
            .changes()
    }
}
```

| Item | What it is |
|---|---|
| `forge::Api` | What an API implements: an id, a path prefix and its routes. The application never implements the platform's `Endpoint` |
| `forge::Routes` | `get`, `post`, `put`, `patch`, `delete` and `sse`, each taking the SDK's handler. The handler runs only after the access check passes |
| `.changes()` | After a `get` or `sse` route that changes something. Required for every operation the purpose marks as changing |
| `forge::App` | What `components` is given: `register` for a component, `api` for an API |
| `forge::who(request)` | The current caller: `subject`, `name` and `kind`, which is a person, a stand-in user or the core. `subject` is stable for a person |
| `forge::topic(name)` | The name of a topic for this deployment |
| `forge::testing` | `app(components).as_user("alice")` calls the application in memory; `start(components)` runs it beside the real sidecar |

### Two paths to one handler

`forge` gives every route to the platform twice. At its own path, such as `/items/{itemId}`, the route
asks the platform for a verified token: the platform checks the token against the issuer the core
named in the service's descriptor and answers `401` itself when there is none. Under `/_forge/call`,
such as `/_forge/call/items/{itemId}`, the route is open to the core's service identity alone. Both
run the same handler after the same check. No token is read or verified in the application's process.

### The decision

The check decides from the caller and the person the platform established for the connection, never
from a header alone.

| Caller | Path | Mode | Admitted to | Otherwise |
|---|---|---|---|---|
| A person, through the gateway | the route's own | `running` | Every route, with a token the platform verified against the installation's identity provider and that carries `FORGE_APPLICATION_ROLE` | `401` from the platform without a verified token, `403` without the role |
| A person, through the gateway | the route's own | `proving` | Nothing: the proving copy is not exposed | `403` |
| Anyone else | the route's own | any | Nothing | `401` from the platform, or `403` |
| The core | `/_forge/call` | `running`, `proving` | Routes that only read | `403` |
| The core with `x-forge-stand-in: <name>` | `/_forge/call` | `running` | Nothing | `403` |
| The core with `x-forge-stand-in: <name>` | `/_forge/call` | `proving` | Every route, as that stand-in user | |
| Any other service | `/_forge/call` | any | Nothing | `403` from the platform |
| A local caller | `/_forge/call` | `local` | Every route, as the stand-in user named by `x-forge-stand-in` | `401` |

`forge::run` refuses to start in a cluster without `FORGE_MODE`, so `local` cannot be reached on a
deployed service.

## `/_forge/spec`

`forge` registers one endpoint of its own, at `/_forge`, admitted to the core alone. Beside the routes
under `/_forge/call` it answers `GET /_forge/spec`:

```json
{
  "template": "2",
  "sdk": "0.22.0",
  "routes": [ { "method": "GET", "path": "/items/{itemId}", "streaming": false, "changes": false } ],
  "components": [ { "id": "item", "kind": "event-sourced-entity" } ],
  "topics": { "consumes": ["proving.3.deliveries"], "produces": ["proving.3.shipments"] }
}
```

The core uses it to probe every route, to match the routes against the purpose's operations, and to
learn which topics the proving copy uses.

## `forge::topic`

```rust
fn source() -> Source {
    Source::topic(forge::topic("deliveries")) // "deliveries" running, "proving.3.deliveries" on the proving copy
}
```

A topic named any other way would be the same topic on both deployments, so the proving copy would read
the running application's messages. The guard test refuses it.

## The guard test

`src/main.rs` holds one test. It builds the service without starting it and fails, naming the route or
component, when an endpoint or a route carries an access rule other than the two `forge` gives; when
the service has an MCP endpoint; or when a topic name was not made by `forge::topic`. An application
cannot claim `/_forge` or register a platform endpoint of its own, because `forge::App` has no way to
say so. The test runs in every workflow run, so a commit that fails it has no image.
