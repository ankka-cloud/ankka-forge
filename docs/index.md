---
title: ankka-forge
description: An ankka instance that builds its own application — a builder states its purpose in conversation, and the instance writes, proves and deploys a TypeScript ankka service beside itself.
kind: concept
related: [concepts/core-and-application.md, get-started/install.md, get-started/first-application.md]
---

# ankka-forge

An ankka-forge instance is installed empty on an [ankka](https://docs.ankka.cloud/) installation. A
**builder** signs in and tells it, in a few sentences, what it is for. The instance answers with a
**proposal**: the operations the application will offer, what it leaves out and why, and the
**acceptance checks** that will decide whether it works. When the builder confirms, the instance's agent
writes a TypeScript ankka service into a GitHub repository, the repository's workflow tests and builds
every attempt, and the core proves each version on a copy of the application before it replaces the
one people use. Told more, the same application grows. Asked, the instance answers questions about
itself from what it can read, and can change nothing while it does.

![How ankka-forge builds an application. A builder, a person with no terminal and no code, tells the forge core what the system is for, in conversation. The core runs in an ankka project on your cluster, installed once by an operator, and the agent cannot change it. Inside the core, the Conversation answers the purpose with a proposal: the operations, what is left out, and the acceptance checks. When the builder confirms, the Builder agent writes code and tests into a GitHub repository, which holds the application's source and is written only by the forge. On every commit a workflow run tests the attempt and builds its image. The change, a durable workflow in the core, deploys that image to the proving copy, a second deployment of the application with data of its own, and runs the acceptance checks there; a failure goes back to the Builder agent. A proven version replaces the running application, one ankka service at its own address, which application users call without ever meeting the forge. Nothing is written or deployed until a proposal is confirmed, no version reaches people unproven, and the core runs none of the code the agent writes.](assets/diagrams/how-it-works.svg)

## What it promises

- **Nothing changes outside the instance until a builder confirms a proposal.** A conversation can
  store a proposal and do nothing else; confirming it is the only way a repository is written or a
  service deployed.
- **No version reaches people unproven.** A version runs as the application only after its
  repository's tests passed, its fixed parts were confirmed untouched, and every acceptance check
  passed against the **proving copy**, a second deployment with data of its own.
- **People's data is read, never tested.** Acceptance checks run on the proving copy only. Around a
  replacement the core reads a sample of the records people stored, before and after, and puts the
  previous version back if a record that answered before no longer does.
- **Questions are read-only by construction.** The agent that answers a builder holds no tool that
  can change anything, so no wording of a question, and no text in a stored record, can make it.
- **A change survives the core restarting.** A change resumes where it was, and nothing the outside
  world sees happens twice: one repository, each edit once, each deployment once.
- **Two roles.** An **application user** calls the application. A **builder** talks to the instance.
  One person may hold both.

## The parts

| Part | What it is |
|---|---|
| The core | A Scala ankka service the operator installs: the conversation, the agents, the loop that builds and deploys, and the answers to questions. The agent cannot change it. |
| The application | One TypeScript ankka service, written by the agent, in one GitHub repository, at its own address. It starts as nothing. |
| The proving copy | The application deployed a second time, not exposed, where every new version is checked first. |
| The repository | The application's source, created by the core from a template it carries. Its `main` is always the running version. |

[The core and the application](concepts/core-and-application.md) explains the split, and
[How a change runs](concepts/changes.md) follows a request from proposal to running application.

## Where to start

- An operator installing an instance: [Install an instance](get-started/install.md).
- A builder with an instance: [Your first application](get-started/first-application.md).
- Someone calling an application an instance built: [Call the application](build/call-the-application.md).
