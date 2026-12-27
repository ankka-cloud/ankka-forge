---
title: Limitations
description: What a forge instance does not do, and the limits a builder or operator will meet — scope, the agent's toolbox, what proving can and cannot catch, and the platform's own gaps.
kind: reference
related: [concepts/core-and-application.md, concepts/asking.md, deploy/troubleshooting.md]
---

# Limitations

## Scope

- **The instance changes its application, never its own core.** Upgrading the core is the operator's
  job.
- **Asking reads; it never changes.** The instance does not correct a record, unstick a process or call
  a changing operation on anyone's behalf. It describes such a remedy instead.
- **The application is an HTTP API.** It has no user interface; the core's page is for builders.
- **People are managed in the identity provider.** The forge has no screen for who exists or which roles
  they hold.
- **One operator, one instance, one purpose.** A second purpose is a second installation in another
  organization and project.
- **Retiring an instance** is done with the platform's own tools. The repository is the operator's to
  keep.
- **Builder is one role.** A role that may ask and not change does not exist.

## What the agent can build

- **No new crates.** The application uses the platform's SDK, `serde` and Rust's standard library. It
  cannot call another system over HTTP, and has no library for dates, regular expressions or hashing. A
  request that needs more is left out of the proposal, with the reason.
- **Topics need a broker** the operator supplies (`FORGE_BROKER`). Without one, anything that needs topics
  is left out.
- **Rust only**, with what the platform offers a Rust service and the access check covers: entities,
  views, workflows, timers, HTTP endpoints, agents and topics. No MCP endpoint, no WebSocket route and
  no route that reads a streamed request.
- **The limits on a change are not measured with a Rust application.** The defaults of 12 attempts, 15
  million tokens and 45 minutes may need raising for an application that takes long to compile.
- **A change takes minutes, most of it compiling.** Every attempt is compiled, linted, tested and built
  into an image by the repository's workflow before it can be proven.
- **Formatting is not checked.** The source the agent writes is linted, with warnings as errors, and
  not formatted.
- **The agent cannot see the application's output.** The instance does not read the application's
  logs, so the agent learns from the workflow's results, the platform's reported state and the
  acceptance checks.

## What proving can and cannot catch

- **A judged answer can be judged wrongly.** Where a check states what an answer must convey, a model
  decides.
- **The repository's tests run agents against a scripted model and topics without a broker**, so the
  proving copy is the first place either meets the real thing.
- **The sweep around a replacement reads a sample.** It finds a sampled record the new version cannot
  read at all. It does not find a record outside the sample, or one that reads back wrongly rather than
  not at all.
- **A version put back may meet records its successor wrote** in the moments it ran.
- **The access check runs in the same process as code the agent wrote.** The core confirms for every
  version that it is intact and that every route is behind it. That catches mistakes; it does not make
  the check proof against code written to defeat it from inside.

## Numbers

| Limit | Value |
|---|---|
| Records a finding operation returns | At most 1,000; an answer resting on a full listing says so |
| A withdrawn role is honoured for | Up to five minutes, the life of a token; under a leave, one minute for a new call and about six for a change's stream |
| A change | 12 attempts, 15 million tokens, 45 minutes, by default |
| A turn | 30 tool calls, 600 seconds, by default; at most 870 seconds |
| `eventually` on a check step | 20 seconds |
| A message expected on a topic | 60 seconds |
| Changes at a time | One |

## Usage and cost

- **Model usage is counted, not priced.**
- **The application's agents' usage is neither limited nor shown by the instance.** The instance
  does not read what the application spent. Give the application its own key and limit it at the provider.
  The proving copy uses the same key, so checking a version that has agents costs usage too.
- **The proving copy is permanent.** It costs a second deployment and a second store for the life of the
  instance, and a new epoch leaves the old one in place.

## The platform

- **Credentials reach the cluster by `kubectl`.** The platform has no command for Secrets.
- **The core depends on GitHub being reachable.** A change waits and retries, and fails naming GitHub if
  it gives up.
