# application

An [ankka](https://docs.ankka.cloud/) service in Rust: one process, with the ankka sidecar beside it.
It was written by an ankka-forge instance for the purpose in [`PURPOSE.md`](PURPOSE.md), which also
lists the acceptance checks every version had to pass before it ran.

Needs Rust 1.99.1, which `rust-toolchain.toml` names and `rustup` installs, and Docker for the slow
tests and to run it locally.

## What is here

| Path | What it is |
|---|---|
| `src/` | The application. `src/lib.rs` declares its modules and registers every component and API |
| `tests/` | The application's own tests |
| `src/main.rs` | The entry point, and the test that holds the forge's rules |
| `forge/` | The forge's fixed parts, a crate of their own: the access check every route goes through, the only way to declare a route, topic names, and the tests that hold them |
| `Cargo.toml`, `Cargo.lock` | The dependencies, which are fixed |
| `PURPOSE.md` | What this version was built to do |
| `.github/workflows/ci.yml` | On every push: lint, test, then build and push the image `ghcr.io/<owner>/<repository>:<commit>` |

The forge does not let its agent change anything but `src/` (without `src/main.rs`) and `tests/`.
There is no deploy workflow and no credential for an installation in this repository: the forge
instance deploys the images this repository builds.

## Test

```bash
cargo clippy --workspace --all-targets --features slow -- -D warnings
cargo test --workspace                    # in memory, milliseconds
cargo test --workspace --features slow    # and beside the real sidecar, through Docker
```

The tests in `forge/` hold the access check, and the one in `src/main.rs` fails the build if the
application breaks one of the forge's rules. Formatting is not checked.

## Who may call it

Every route is declared with `forge::Routes`, and is served twice by the same handler.

At its own path it is for people. The platform admits a request there only with a token from the
installation's identity provider, and the application then asks for the application-user role:

```bash
curl -H "Authorization: Bearer $TOKEN" https://application-<project>.<base domain>/items/widget
```

The forge's page shows a signed-in person their token. Under `/_forge/call` it is for the forge
instance, which the platform recognises by its certificate: the forge reads through it, and on the
proving copy acts as the stand-in users of an acceptance check. Inside a route, `forge::who(request)`
says who is calling.

## Run locally

```bash
docker compose up -d                    # Postgres and the sidecar
cargo run                               # this process, on port 9010, where the sidecar finds it
curl -H 'x-forge-stand-in: alice' localhost:9000/_forge/call/items/widget
```

Locally (`FORGE_MODE` unset, outside a cluster) there is no identity provider: requests go to
`/_forge/call`, and the header `x-forge-stand-in` names the caller. On Linux the sidecar's container
cannot reach this machine's loopback, where the process listens: there, `FORGE_LISTEN=0.0.0.0 cargo run`.

## Deploy by hand

With the [ankka CLI](https://docs.ankka.cloud/get-started/install/) logged in to an installation:

```bash
image=ghcr.io/<owner>/<repository>:<commit>    # pushed by ci.yml
ankka services deploy application "$image" -f service.json
ankka services expose application
```

Set the access check's environment in `service.json`'s `env` first: `FORGE_MODE=running`,
`FORGE_PROJECT`, `FORGE_CORE` and `FORGE_APPLICATION_ROLE`, and the identity provider whose tokens
the platform verifies: `ANKKA_AUTH_ISSUERS=users`, `ANKKA_AUTH_USERS_ISSUER`,
`ANKKA_AUTH_USERS_JWKS_URL` and `ANKKA_AUTH_USERS_AUDIENCE`. Without `FORGE_MODE` the process refuses
to start in a cluster. The installation must be able to pull the image: `ankka projects registry set`
with a token that can read packages, or make the package public.
