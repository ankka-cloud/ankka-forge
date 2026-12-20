# Implementation Plan: The Application Is Written in Rust

**Branch**: `002-rust-application` | **Date**: 2026-12-20 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/002-rust-application/spec.md`

## Summary

The application an instance builds becomes a Rust process beside the ankka sidecar, on ankka
0.22.0. The core stays a Scala service and keeps its loop: propose, write, check, prove, replace.
What changes is the template the repository starts from, the fixed parts inside it, how a person's
token is verified, what the Builder is taught, and how a failed workflow run is reported.

The approach, from [research.md](research.md):

- The fixed parts are a **protected crate, `forge`**, in the application's workspace. The agent
  describes an API to it (`forge::Api`, `forge::Routes`) and registers through `forge::App`, which
  has no way to register a platform endpoint. A route outside the access check does not compile
  (R1).
- **The platform verifies tokens.** Every route is served twice by one handler: at its own path
  with the SDK's authenticated rule, and under `/_forge/call` with a rule that admits the core's
  service identity alone. The check in `forge` decides from the caller and the principal the
  platform established. No token is read in the process (R2).
- **The probe is a call to a route's own path with nothing**, expecting the platform's `401`. No
  probe header exists (R3).
- The core **names the issuer in the descriptor** and stops carrying keys: the sidecar fetches
  them and follows a rotation. `KeysRefresh` and its state are removed (R4).
- The **dependency list is fixed**: `ankka`, `forge`, `serde`, `serde_json`. One pinned compiler.
  `unsafe` is forbidden (R5).
- The workflow **lints with warnings as errors, tests, and builds**; formatting is not checked.
  Dependencies compile in an image layer of their own and both jobs cache (R6).
- A failed run is reported as **the compiler's diagnostics and the test harness's failure
  blocks** (R7).

## Technical Context

**Language/Version**: Scala 3.9.0 on JDK 21 (core, unchanged); Rust 1.99.1, edition 2024
(application template)

**Primary Dependencies**: ankka 0.22.0 (`ankka-{sdk,runtime,http,agent,testkit}` for the core;
crate `ankka` for the template; sidecar image at the same version; protocol 1.24)

**Testing**: munit through `sbt test` (core); `cargo test` and `cargo clippy` (template);
`tools/check-builder-examples.sh` (the Builder's examples)

**Target Platform**: an ankka 0.22 installation; GitHub-hosted runners build the application

**Constraints**: the agent has no shell; the application's dependencies are fixed; nothing
installation-specific in the repository

## Project Structure

```text
application-template/         the Rust template: first commit of an application's repository
├── Cargo.toml, Cargo.lock    protected: the fixed dependencies
├── rust-toolchain.toml       protected: the compiler
├── src/main.rs               protected: forge::run(application::components), the guard test
├── src/lib.rs                the agent's: components(app)
├── tests/                    the agent's
└── forge/                    protected crate: access, api, guard, spec, topics, testing
core/                         the core
├── project/TemplatePack.scala            owners and digests of the template's files
└── src/main/scala/forge/
    ├── template/Template.scala           the agent's paths
    ├── platform/Descriptors.scala        the application's descriptor, with the issuer
    ├── proving/ApplicationCalls.scala    where a call goes: own path, or /_forge/call
    ├── proving/Proving.scala             the probe
    └── github/CheckOutput.scala          the failure report
tools/                        render-template.sh, fetch-guidance.sh, check-builder-examples.sh
```

## What is verified, and what is not

Verified on a development machine, against the published 0.22.0 crate and sidecar image:

- The core's tests: 86 pass.
- The template: lint clean; 26 tests without Docker; the sidecar test, which shows the platform
  answering `401` at a route's own path with no token, and under `/_forge/call` to a caller that is
  not the core.
- The Builder's nine example files compile, lint and pass, including an agent with a tool and a
  restart beside the sidecar.
- The image builds: 15 MB, 72 seconds from nothing and 46 seconds with the dependency layer kept.
- The documentation builds with no problems.

Not verified, because no installation was available:

- **SC-001, SC-002, SC-003**: a change from an empty instance to a running Rust application.
- **SC-004**: the time of a second workflow run on GitHub. The application's workflow has not run
  on GitHub at all: its action versions, its cache and its toolchain step are untried there.
- **SC-007**: the limits measured with a Rust application. The limitations page states the
  45 minutes and 12 attempts as limits, not as measurements with Rust.
- **The issuer's address.** The descriptor names the identity provider's keys at the address the
  core reaches them on, trusted by the service authority mounted in the sidecar. The operator's
  source says the sidecar receives the `ANKKA_AUTH_` variables and holds the service identity. A
  token has not been verified this way on an installation.
