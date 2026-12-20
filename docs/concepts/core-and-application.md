---
title: The core and the application
description: Why an instance is split into a fixed core the operator installs and an application the agent grows, what each holds, and where each runs.
kind: concept
related: [concepts/changes.md, concepts/roles-and-access.md, reference/application-repository.md]
---

# The core and the application

An instance has two parts. The **core** is what the operator installs: a Scala ankka service holding
the conversation, the agents, the loop that builds and deploys, and the answers to questions. The
**application** is what the instance has built for its purpose: one TypeScript ankka service, written
by the agent, in one GitHub repository, changed again and again. The agent can change the application
and cannot change the core, so whatever it writes, the machinery that checks and deploys its work is
the same machinery that was installed.

## Where each part runs

Everything runs in one ankka project, and so in one Kubernetes namespace, `ankka-<project>`:

| Service | What it is | Exposed |
|---|---|---|
| `forge` | The core | Yes, at `https://forge-<project>.<base domain>` |
| `application` | The running application, the version people use | Yes, at `https://application-<project>.<base domain>`, once the first change is done |
| `application-proving-<epoch>` | The proving copy, where every version is checked first | No |

The names `forge` and `application` are configuration (`FORGE_CORE_SERVICE`, `FORGE_APPLICATION`). Each
service has its own store in the project's database. A TypeScript service runs as two containers, the
application's code and the ankka sidecar, so its pods show `2/2`; the core shows `1/1`.

## What the core holds

| Record | What it is |
|---|---|
| The instance | The purpose, the running version and the one before it, the application's state (`none`, `changing`, `running` or `failed`), the change in progress, the repository and the address |
| Proposals | Each proposal, immutable once stored, and what became of it: confirmed, discarded or stale |
| Changes | Each change's stage, every step it took, its limits, usage and outcome, and who confirmed or cancelled it |
| Conversations and turns | Each builder's conversations, each message and its answer, and what each answer rested on |
| Sessions | A signed-in person's tokens, keyed by a cookie |

Sessions are the only place the core stores a credential, and the credentials there belong to the
person who signed in. Everything the operator supplies is held in memory, handed to the clients that
need it, and scrubbed from anything the core stores or shows.

## What the application holds

Whatever the agent wrote it to hold. The core does not model the application's data; it learns about
it through the operations the purpose requires for every kind of record, one that finds them and one
that reads one back, and calls those as itself.

## Why the core does not run the application's code

The core runs no generated code. The application's code is tested by its repository's workflow on
GitHub's runners and runs only in its own services. The core reads the workflow's result, deploys the
image the workflow built through the platform's control plane, and calls the deployed service over
HTTP. Whatever the agent writes, it cannot reach the core's process, its credentials or its store.

## Why the repository builds and the core deploys

The repository's workflow type-checks and tests every commit and pushes its image to `ghcr.io`, using
nothing but the job's own token. There is no deploy workflow and no credential for the installation in
the repository: the core deploys, with a deploy token the operator gave it. A hosted workflow run
could not reach an installation that is not on the internet, and one repository would otherwise need
to deploy itself as two services, the proving copy and the running application.

## The application keeps answering without the core

The application is an ordinary ankka service with its own address and its own access check. Stopping,
restarting or redeploying the core does not affect it; only a change, which the core drives, replaces
it.
