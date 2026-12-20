# ankka-forge

[![ci](https://github.com/ankka-cloud/ankka-forge/actions/workflows/ci.yml/badge.svg?event=pull_request)](https://github.com/ankka-cloud/ankka-forge/actions/workflows/ci.yml) [![license](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE.md)

**Describe the system you need. It builds itself.**

ankka-forge is an application that starts empty and grows into the one you asked for. You run one
forge instance on an [ankka](https://docs.ankka.cloud/) cluster, open its page, and say in a few
sentences what the system is for. The instance answers with a proposal you can read: what the system
will do, what it leaves out and why, and the checks that will decide whether it works. Confirm it,
and the instance writes the service, tests it, proves it on a copy of itself, and puts it into
service at its own address. Say more later, and the same application grows.

There is no terminal, no project to set up and no code to read. The conversation is the
specification, and the person in it does not need to be a developer.

## Why

Getting a service onto a platform today is a developer's job: write the code, write the tests, build
an image, deploy it, and do it all again for every change. An agent in a terminal shortens the
typing and leaves the rest where it was. Someone still has to drive it, review what it wrote, and
own the deploy.

A forge instance owns the whole loop, and is built so that it can be trusted with it:

- **Nothing changes until you confirm.** A conversation can store a proposal and do nothing else.
  Confirming one is the only way code is written or a service deployed.
- **No version reaches people unproven.** Every version passes its own tests, then every acceptance
  check, on a second deployment with data of its own, before it replaces the one people use.
- **People's data is read, never tested on.** Around a replacement the instance reads a sample of
  what people stored, before and after, and puts the previous version back if a record that
  answered before no longer does.
- **The agent can change the application and nothing else.** The part that checks and deploys its
  work is a fixed core it cannot touch, and the core runs none of the code the agent writes.
- **Asking is read-only by construction.** The instance answers questions about itself and its
  data with an agent that holds no tool that can change anything.
- **A change survives a restart.** It is a durable workflow on ankka: it resumes where it was, and
  nothing the outside world sees happens twice.

## How it works

![How ankka-forge builds an application. A builder, a person with no terminal and no code, tells the forge core what the system is for, in conversation. The core runs in an ankka project on your cluster, installed once by an operator, and the agent cannot change it. Inside the core, the Conversation answers the purpose with a proposal: the operations, what is left out, and the acceptance checks. When the builder confirms, the Builder agent writes code and tests into a GitHub repository, which holds the application's source and is written only by the forge. On every commit a workflow run tests the attempt and builds its image. The change, a durable workflow in the core, deploys that image to the proving copy, a second deployment of the application with data of its own, and runs the acceptance checks there; a failure goes back to the Builder agent. A proven version replaces the running application, one ankka service at its own address, which application users call without ever meeting the forge. Nothing is written or deployed until a proposal is confirmed, no version reaches people unproven, and the core runs none of the code the agent writes.](docs/assets/diagrams/how-it-works.svg)

An instance has two parts. The **core** is what an operator installs: an ankka service holding the
conversation, the agents and the loop that builds and deploys. The **application** is what the
instance has built for its purpose: an ankka service the agent writes into a GitHub repository of
its own, changed again and again. The repository's workflow tests and builds every attempt; the
core deploys what it built to the **proving copy**, runs the acceptance checks there, and hands a
failure back to the agent to correct. Only a version that passed everything replaces the running
application. [How a change runs](docs/concepts/changes.md) follows one from proposal to service.

## Where it is

It is early. A [release](https://github.com/ankka-cloud/ankka-forge/releases) is the core's image and
the descriptor to deploy it with. The first instance built a small shop's stock room from a
two-sentence request in 14 minutes and four provings. It wrote TypeScript. The forge now writes Rust,
and that is tested here but has not yet been run on an installation.

What an instance does today, and what it does not:

- It builds **one application, one service**, as an HTTP API. A second purpose is a second instance.
- It writes **Rust**: entities, views, consumers, workflows, timers, agents and HTTP endpoints. It
  cannot add crates, so the application cannot call another system over HTTP.
- The builder is **a person signed in to the instance's page**. An agent cannot yet take that seat.
- A change is bounded: 12 attempts, 15 million model tokens and 45 minutes by default.

[Limitations](docs/reference/limitations.md) is the full list, with the numbers.

Where it is going: more than one service per instance, and a builder that is another agent as readily
as a person.

## Documentation

The documentation is in [`docs/`](docs/), plain Markdown that reads on GitHub. Start with
[`docs/index.md`](docs/index.md), then [Install an instance](docs/get-started/install.md) and
[Your first application](docs/get-started/first-application.md). To read it as a site:

```bash
uv run --project tools/docs docs serve
```

A release publishes the same site at [forge.ankka.cloud](https://forge.ankka.cloud/). The specification,
plan and design the forge was built from are in
[`specs/001-describe-build-deploy/`](specs/001-describe-build-deploy/).

## What is here

| Path | What it is |
|---|---|
| `core/` | The core: a Scala ankka service. `sbt test` |
| `application-template/` | The first commit of every application's repository: the platform's Rust template plus the fixed parts in the `forge` crate. `cargo test --workspace` |
| `deploy/` | The core's descriptor, `service.json`; a release attaches it with its image filled in |
| `tools/` | `render-template.sh` and `fetch-guidance.sh` for a platform upgrade, `check-builder-examples.sh`, and the docs tool's project |
| `docs/`, `mkdocs.yml` | The documentation |
| `plugin/` | A Claude Code plugin with the documentation's skills, rendered from `tools/docs/skill/` |

## Requirements

JDK 21, sbt, Rust (the version in `application-template/rust-toolchain.toml`) and Docker to build and
test; [uv](https://docs.astral.sh/uv/) for the documentation. An ankka 0.22 installation, a GitHub
account and two Anthropic API keys to run an instance.

## Licence

Apache 2.0. See [LICENSE.md](LICENSE.md).
