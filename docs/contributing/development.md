---
title: Develop the core
description: Build and test the core and the application template, how the core's code is laid out, how its tests replace everything outside it, and the rules a change to the core keeps.
kind: contributing
languages: [scala, rust]
related: [contributing/platform-upgrade.md, deploy/deploy-the-core.md, contributing/documentation.md]
---

# Develop the core

The repository holds the core (`core/`, Scala, sbt), the application template (`application-template/`,
Rust, cargo), the tools that make and check the template (`tools/`), the core's descriptors
(`deploy/`) and this documentation. The specification, plan, contracts and research that the core was
built from are in `specs/001-describe-build-deploy/`, a record of how it came to be.

## Build and test

Needs JDK 21, sbt, Docker and Rust. `rustup` installs the compiler `application-template/rust-toolchain.toml`
names the first time cargo runs there.

```bash
cd core && sbt test                                   # the core: rules, entities, workflows, agents, endpoints, restarts
cd application-template && cargo test --workspace --features slow   # the access check and the guard
tools/check-builder-examples.sh                       # the Builder agent's examples compile, lint and pass
```

CI (`.github/workflows/ci.yml`) runs all three on every pull request, builds the template's image, and
checks that each commit and the pull request's title are Conventional Commits. `main` takes changes by
pull request only, with those checks passed on a head up to date with it, and nothing is built again
after a merge. Enable the same commit check locally with `git config core.hooksPath .githooks`.

Without `--features slow` the template's tests need no Docker. With it they start Postgres and the
platform's sidecar in Docker; the sidecar image is published for amd64 only, so on an arm64 machine they
run emulated and take longer.

## Layout of the core

| Package | What it holds |
|---|---|
| `forge` | `Config` (every environment variable), `Wiring` (the clients and settings every component reads), `Forge` (builds the wiring), `Main` |
| `forge.domain` | The purpose, proposal rules, the difference between purposes, a change's steps and limits |
| `forge.application` | Entities, the change and turn workflows, the steps they take, timed actions |
| `forge.agents` | The Conversation, Builder and Judge agents, their instructions, the model providers |
| `forge.proving` | Running acceptance checks, probing, protected paths, read-back and sweep, calls to the application |
| `forge.github` | The GitHub client and scrubbing of workflow output |
| `forge.platform` | The control plane client, the descriptors the core applies, the start-up checks |
| `forge.access`, `forge.api` | Sign-in, sessions, the page and the JSON routes |

The agents' instructions are Markdown under `core/src/main/resources/instructions/`. The platform's
guidance the Builder agent reads is under `core/src/main/resources/guidance/`, fetched by
`tools/fetch-guidance.sh`. The page is plain HTML, CSS and JavaScript under
`core/src/main/resources/page/`.

## How the tests replace the outside world

`ForgeFixture` runs the whole core in one process, over real HTTP on loopback, against fakes of
everything outside it, and with a scripted model:

| Fake | Stands for |
|---|---|
| `FakeGitHub` | Repositories, refs, trees, commits, workflow runs and their logs |
| `FakeControlPlane` | Service apply, status, history, expose, registry credential |
| `FakeApplication` | The deployed application and proving copy: `/_forge/spec`, the access check's answers, records |
| `TestIdentity` | The identity provider: keys, tokens, the code flow |
| `ChangeScripts` | Scripted Builder conversations for a change, step by step |

Each fake can hold a call, so a test can restart the core (`restartService()`) at any chosen point and
check that nothing outside happened twice. `RestartSuite` does that for every stage of a change.

The scripted model never sends tool arguments the way the real provider does. The provider is the
platform's, and its wire format is tested there.

## Rules a change to the core keeps

1. **Every outside effect asks before it acts.** A new effect has a key the outside world can be asked
   about, and a step checks for it before acting, so a repeat after a restart finds it done.
2. **A workflow step is short.** It reads the outside world once, and either moves on or pauses and runs
   again. A wait has a bound and ends with a note naming what it waited for.
3. **A workflow step never asks the Builder agent for its state.** The agent may be inside a tool waiting
   on that same workflow. Read its usage from its task's session record instead.
4. **An agent's power is its tools.** Do not give the Conversation agent a tool that changes anything,
   or the Builder agent one that reaches outside its branch's `src/` and `test/`.
5. **No credential in anything stored or shown.** Values from `Config.secrets` are scrubbed from
   workflow output, tool results and answers, and never written to an entity.
6. **The core's JSON writes every field.** HTTP answers use `api/Wire.scala`'s codec configuration, which
   writes fields equal to their defaults; the page relies on it.
7. **A timer that re-arms takes a new name.** A fired timer is deleted by name once its handler
   succeeds, so `Heartbeat` re-arms as `hb-<kind>-<id>-<n>`.

## Logging

Each model call is logged by `LoggingModel` under `forge.model.<role>`, each turn under `forge.turn`, each
Conversation tool under `forge.conversation`, and each Builder request under `forge.builder`. Log the kind
and size of an argument, never its content.

## Deploying a build

[Deploy the core](../deploy/deploy-the-core.md) has the steps.
