---
title: Upgrade the platform
description: Move the core and the application template to a new ankka release — the SDK and runtime versions, the rendered template, and the Builder agent's guidance.
kind: contributing
related: [contributing/development.md, reference/application-repository.md]
---

# Upgrade the platform

The forge depends on one ankka release in three places: the core's SDK and runtime, the application
template rendered from the platform's Rust project template, and the platform guidance the Builder
agent reads. An upgrade moves all three together, so the agent is taught the SDK the template builds against.

## 1. The core

Raise the ankka version in `core/build.sbt`, which also sets the descriptor's `runtime`, and `Protocol` in
`Descriptors.scala` (the sidecar protocol the template's SDK speaks), then run the core's tests.
`core/src/main/resources/application.conf` overrides two platform settings, the ask timeout and the
idle passivation timeout; check that both still exist under the same names.

## 2. The template

```bash
tools/render-template.sh <ankka-repo> <version>
```

This renders the platform's Rust template at that release, the way `ankka init application --language
rust` does, into `target/template-base/`, removes what the forge does not use (the deploy workflow and
the sample service with its tests), and prints how `application-template/` differs from it. Review the
difference and carry the platform's changes into `application-template/` by hand, keeping the forge's
own files: the `forge` crate, `src/main.rs`, and its edits to `Cargo.toml`, `rust-toolchain.toml`,
`Dockerfile`, `docker-compose.yml`, `.github/workflows/ci.yml` and `README.md`. Raise the `ankka`
version in `Cargo.toml` and `forge/Cargo.toml`. Then:

```bash
cd application-template && cargo update -p ankka && cargo test --workspace --features slow   # rewrites Cargo.lock
tools/check-builder-examples.sh
```

`--init` writes `application-template/` from scratch instead.

`rust-toolchain.toml` names one compiler, so that a lint added by a later one cannot fail an
application's workflow on a commit that changed nothing. Raise it deliberately, and run the lint and
the examples when you do.

The template's protected files are packed into the core at build time with their git blob SHAs, which
the core compares against every commit before deploying it. Nothing brings an existing application's
protected files up to date: an instance whose core carries a changed template fails every later
change's protected-path check, because the agent cannot write them. Upgrading the template of an
instance that already has an application means committing the new protected files to its `main` by
hand first.

## 3. The guidance

```bash
tools/fetch-guidance.sh <version>
```

This fetches the platform's guidance for writing Rust services at the tag `ankka-v<version>` of
the marketplace repository, from a clone beside this one when it has the tag, or from the tag's archive.
It writes the seven skills that apply to a Rust service under
`core/src/main/resources/guidance/skills/`, the reference pages behind them under `pages/`, and an
`index.json` of the pages.

The Builder agent's own instructions, `core/src/main/resources/instructions/builder.md`, teach by
example. `tools/check-builder-examples.sh` writes every example into a copy of the template and
lints and tests it, so an SDK change that breaks an example fails CI.
